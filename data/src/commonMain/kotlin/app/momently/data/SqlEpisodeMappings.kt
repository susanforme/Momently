package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.EpisodeCandidate
import app.momently.media.EpisodeMapping
import app.momently.media.EpisodeMappings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal class SqlEpisodeMappings(private val db: MomentlyDatabase) : EpisodeMappings {
    private val queries = db.episodeMappingQueries

    private fun decode(rows: List<Pair<String, String>>) = rows.groupBy({ it.first }, { it.second })
        .map { (json, ids) -> EpisodeMapping(Json.decodeFromString<EpisodeCandidate>(json), ids.toSet()) }

    override fun observe(seriesId: String) = queries.forSeries(seriesId, ::Pair).asFlow()
        .mapToList(Dispatchers.IO).map(::decode).flowOn(Dispatchers.Default)

    override suspend fun apply(
        seriesId: String, candidate: EpisodeCandidate, localEpisodeIds: Set<String>, expected: EpisodeMapping?,
    ): Unit = withContext(Dispatchers.IO) {
        val targets = localEpisodeIds.toSet()
        val key = candidate.key
        require(expected == null || expected.candidate.key == key)
        require(targets.isNotEmpty() || expected != null)
        val json = Json.encodeToString(candidate)
        db.transaction {
            check(db.seriesQueries.activeSeries(seriesId).executeAsOneOrNull() != null)
            val current = queries.forKey(seriesId, key.source, key.scope, key.order.name, key.id, ::Pair).executeAsList()
            check(decode(current) == listOfNotNull(expected))
            for (id in targets) check(queries.verifyLocal(id, seriesId).executeAsOneOrNull() != null)
            queries.forget(seriesId, key.source, key.scope, key.order.name, key.id)
            for (id in targets) {
                queries.link(seriesId, key.source, key.scope, key.order.name, key.id, id,
                    candidate.facts.title, candidate.facts.original, json)
            }
        }
    }
}

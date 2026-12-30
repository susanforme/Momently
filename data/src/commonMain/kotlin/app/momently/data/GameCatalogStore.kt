package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlin.time.Clock

internal class SqlGameCatalogStore(private val db: MomentlyDatabase) : GameCatalogStore {
    private val queries = db.gameCatalogQueries

    private fun facts(id: String) =
        queries.factOrigins(id) { source, remote, slug, field, value, original, time ->
            GameFactOrigin(CatalogIdentity(GameCatalog.valueOf(source), remote, slug),
                GameFact.valueOf(field), value, original, time)
        }

    override fun origins(gameId: String) = facts(gameId).asFlow().mapToList(Dispatchers.IO)

    override suspend fun fill(expected: Game, candidate: CatalogGame, fields: Set<GameFact>) =
        withContext(Dispatchers.IO) {
            val draft = expected.details
            val changes = candidate.missingIn(draft).filterKeys { it in fields }
            require(changes.isNotEmpty() && changes.keys == fields)
            val remote = candidate.identity
            require(remote.source != GameCatalog.GRID)
            queries.transaction {
                val row = checkNotNull(queries.catalogTarget(expected.id).executeAsOneOrNull())
                check(row.title == draft.title && row.platform == draft.platform && row.edition == draft.edition &&
                    row.developer == draft.developer && row.publisher == draft.publisher &&
                    row.genre == draft.genre && row.release_date == draft.releaseDate?.toString())
                val links = db.enrichmentQueries.metadataLinks("GAME", expected.id).executeAsList()
                candidate.matchedPage?.let { match ->
                    check(links.any { it.provider == match.provider.name && it.external_id == match.externalId })
                }
                if (remote.source == GameCatalog.WIKI) {
                    checkNotNull(candidate.matchedPage)
                    check(links.none { it.provider == "WIKIDATA" && it.external_id != "Q${remote.id}" })
                }
                if (remote.source == GameCatalog.IGDB) {
                    check(links.none { it.provider == "IGDB" && it.external_id != remote.slug })
                }
                val existing = facts(expected.id).executeAsList()
                check(existing.none { it.field.catalogOnly && it.field in fields })
                check(existing.none {
                    it.identity.source == remote.source && it.identity.id != remote.id &&
                        it.appliesTo(draft)
                })
                check(queries.fillFacts(
                    changes[GameFact.PLATFORM] ?: row.platform, changes[GameFact.EDITION] ?: row.edition,
                    changes[GameFact.DEVELOPER] ?: row.developer, changes[GameFact.PUBLISHER] ?: row.publisher,
                    changes[GameFact.GENRE] ?: row.genre, changes[GameFact.RELEASE] ?: row.release_date,
                    expected.id,
                ).value == 1L)
                val now = Clock.System.now().toEpochMilliseconds()
                for ((field, value) in changes) {
                    db.saveFactOrigin(expected.id, GameFactOrigin(remote, field, value,
                        candidate.original.ifBlank { candidate.title }, now))
                }
            }
        }
}

internal fun MomentlyDatabase.saveFactOrigin(gameId: String, origin: GameFactOrigin) = with(origin) {
    gameCatalogQueries.storeFact(gameId, field.name, identity.source.name, identity.id, identity.slug,
        originalTitle, value, savedAtMillis)
}

internal fun MomentlyDatabase.originsByGame() = gameCatalogQueries.allFactOrigins {
        game, source, remote, slug, field, value, original, time ->
    game to GameFactOrigin(CatalogIdentity(GameCatalog.valueOf(source), remote, slug),
        GameFact.valueOf(field), value, original, time)
}.executeAsList().groupBy({ it.first }, { it.second })

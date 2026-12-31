package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.EnrichmentStore
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private fun validAppId(id: String) = id.toUIntOrNull()?.takeIf { it > 0u }?.toString() == id

data class SteamTitle(val appId: String, val language: String, val name: String) {
    init {
        require(validAppId(appId))
        require(language == "zh-Hans" || language == "en")
        require(name.isNotBlank() && name.length <= 256 && name.none(Char::isISOControl))
    }
}

fun EnrichmentStore.steamTitles(): Flow<Map<String, List<SteamTitle>>> =
    (this as? SqlEnrichment)?.steamTitleStore?.titles ?: flowOf(emptyMap())

fun EnrichmentStore.steamAppId(ref: MediaRef): Flow<String?> =
    if (ref.kind != MediaKind.GAME || this !is SqlEnrichment) flowOf(null) else steamTitleStore.appId(ref.id)

suspend fun EnrichmentStore.savedSteamTitles(appId: String): List<SteamTitle> =
    (this as? SqlEnrichment)?.steamTitleStore?.saved(appId).orEmpty()

suspend fun EnrichmentStore.saveSteamTitles(items: List<SteamTitle>) {
    (this as? SqlEnrichment)?.steamTitleStore?.save(items)
}

internal class SteamTitleStore(db: MomentlyDatabase) {
    private val queries = db.steamTitlesQueries

    fun appId(gameId: String) = queries.gameSteamIds(gameId).asFlow().mapToList(Dispatchers.IO)
        .map { it.singleOrNull()?.takeIf(::validAppId) }.distinctUntilChanged()

    suspend fun saved(appId: String) = withContext(Dispatchers.IO) {
        queries.savedNames(appId, ::SteamTitle).executeAsList()
    }

    suspend fun save(items: List<SteamTitle>) {
        if (items.isEmpty()) return
        withContext(Dispatchers.IO) {
            queries.transaction {
                for (title in items) {
                    queries.saveSteamTitle(title.appId, title.language, title.name)
                }
            }
        }
    }

    val titles = queries.gameTitles().asFlow().mapToList(Dispatchers.IO).map { rows ->
        rows.groupBy({ it.game_id }, { SteamTitle(it.app_id, it.language, it.name) })
    }.distinctUntilChanged().flowOn(Dispatchers.Default)
}

package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.EnrichmentStore
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext

private const val TITLE_TTL_MS = 7L * 24 * 60 * 60 * 1000
private val wikiItem = Regex("Q[1-9][0-9]{0,17}")
private fun validAppId(id: String) = id.toUIntOrNull()?.takeIf { it > 0u }?.toString() == id
private fun nowMillis() = Clock.System.now().toEpochMilliseconds()

/** A missing wikiId indicates the Steam Store itself supplied the name. */
data class SteamTitle(val appId: String, val language: String, val name: String, val wikiId: String? = null) {
    init {
        require(validAppId(appId))
        require(language == "zh-Hans" || language == "en")
        require(name.isNotBlank() && name.length <= 256 && name.none(Char::isISOControl))
        require(wikiId == null || wikiItem.matches(wikiId))
    }
}

fun EnrichmentStore.steamTitles(): Flow<Map<String, List<SteamTitle>>> =
    (this as? SqlEnrichment)?.steamTitleStore?.titles ?: flowOf(emptyMap())

fun EnrichmentStore.steamAppId(ref: MediaRef): Flow<String?> =
    if (ref.kind != MediaKind.GAME || this !is SqlEnrichment) flowOf(null) else steamTitleStore.appId(ref.id)

suspend fun EnrichmentStore.cachedSteamTitles(appId: String): List<SteamTitle> =
    (this as? SqlEnrichment)?.steamTitleStore?.cached(appId).orEmpty()

suspend fun EnrichmentStore.cacheSteamTitles(items: List<SteamTitle>) {
    (this as? SqlEnrichment)?.steamTitleStore?.save(items)
}

internal class SteamTitleStore(db: MomentlyDatabase) {
    private val queries = db.steamTitlesQueries

    fun discardExpired() {
        queries.discardExpiredSteamTitles(nowMillis())
    }

    fun appId(gameId: String) = queries.gameSteamIds(gameId).asFlow().mapToList(Dispatchers.IO)
        .map { it.singleOrNull()?.takeIf(::validAppId) }.distinctUntilChanged()

    suspend fun cached(appId: String) = withContext(Dispatchers.IO) {
        queries.cachedNames(appId, nowMillis(), ::SteamTitle).executeAsList()
    }

    suspend fun save(items: List<SteamTitle>) {
        if (items.isEmpty()) return
        withContext(Dispatchers.IO) {
            queries.transaction {
                discardExpired()
                val deadline = nowMillis() + TITLE_TTL_MS
                for (title in items) {
                    queries.saveSteamTitle(title.appId, title.language, title.name, title.wikiId, deadline)
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val titles = queries.gameTitles().asFlow().mapToList(Dispatchers.IO).transformLatest { rows ->
        // Drop stale names even when the library stays open and no SQL writes occur.
        while (true) {
            val now = nowMillis()
            val fresh = rows.filter { it.expires_at > now }
            emit(fresh.groupBy({ it.game_id }, { SteamTitle(it.app_id, it.language, it.name, it.wiki_id) }))
            val next = fresh.minOfOrNull { it.expires_at } ?: break
            delay((next - nowMillis()).coerceAtLeast(0))
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)
}

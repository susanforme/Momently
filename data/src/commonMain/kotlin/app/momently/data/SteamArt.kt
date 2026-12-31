package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.momently.data.providers.validSteamAchievementIcon
import app.momently.db.MomentlyDatabase
import app.momently.media.AchievementSource
import app.momently.media.ProviderBusyException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SteamIcons(val unlocked: String?, val locked: String?) {
    operator fun get(earned: Boolean) = if (earned) unlocked else locked
}

interface SteamIconFiles {
    fun definitions(appId: String): Map<String, SteamIcons>
    fun readIcon(appId: String, url: String): ByteArray?
}

interface SteamIconSource {
    suspend fun steamIcons(appId: String): Map<String, SteamIcons>
}

private typealias Variant = Pair<String, Boolean>

/** Shared artwork is independent of account snapshots, previews, sync state and translated labels. */
class SteamArt internal constructor(private val db: MomentlyDatabase, private val store: AchievementStore) {
    private val queries = db.steamArtQueries
    private val mapping = Array(8) { Mutex() }
    internal val generation = MutableStateFlow(0L)

    fun links(appId: String): Flow<Map<Pair<String, Boolean>, String>> =
        queries.links(appId).asFlow().map { saved(appId) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private fun saved(appId: String) = queries.links(appId).executeAsList()
        .associate { (it.code to (it.unlocked == 1L)) to it.url }

    private fun targets(gameId: String, appId: String): Map<Variant, String?> = buildMap {
        for (row in queries.webAwards(gameId, appId).executeAsList()) {
            val unlocked = row.unlocked == 1L
            if (unlocked || row.hidden == 0L)
                put(row.code to unlocked, if (unlocked) row.icon else row.locked_icon)
        }
        for (payload in queries.localAwards(gameId).executeAsList()) {
            val snapshot = decodeProgress(payload)
            if (snapshot.externalId != appId) continue
            for (row in snapshot.awards) if (row.unlocked || !row.hidden) {
                val variant = row.code to row.unlocked
                if (variant !in this) put(variant, null)
            }
        }
    }

    // Opening a game can jump ahead of the library download queue.
    suspend fun resolve(
        gameId: String, files: SteamIconFiles?, source: AchievementSource?, onFailure: (Exception) -> Unit = {},
    ) =
        withContext(Dispatchers.IO) {
            mapping[gameId.hashCode().mod(mapping.size)].withLock {
                val app = db.steamTitlesQueries.gameSteamIds(gameId).executeAsList().singleOrNull()
                    ?: return@withLock emptyList()
                val wanted = targets(gameId, app)
                if (wanted.isEmpty()) return@withLock emptyList()
                val previous = saved(app)
                val urls = mutableMapOf<Variant, String>()
                fun add(key: Variant, url: String?) {
                    if (url != null && validSteamAchievementIcon(url, app)) urls[key] = url
                }
                wanted.forEach { (key, url) -> add(key, url ?: previous[key]) }
                fun supplement(icons: Map<String, SteamIcons>) {
                    for (key in wanted.keys) if (key !in urls) add(key, icons[key.first]?.get(key.second))
                }
                if (urls.size < wanted.size && files != null) supplement(files.definitions(app))
                if (urls.size < wanted.size && source is SteamIconSource) {
                    try { supplement(source.steamIcons(app)) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { onFailure(e) }
                }
                db.transaction {
                    for ((key, url) in urls) if (previous[key] != url)
                        queries.rememberLink(app, key.first, if (key.second) 1L else 0L, url)
                }
                urls.values.distinct().map { app to it }
            }
        }

    /** Initial emission covers old databases. Subsequent emissions follow confirmed imports and restores. */
    suspend fun maintain(files: SteamIconFiles?, source: AchievementSource?) = withContext(Dispatchers.IO) {
        // New Web API imports have a separate download checkbox. Recover existing web sets at startup.
        val existing = db.steamAchievementsQueries.allSets().executeAsList().map { it.game_id }
            .toMutableSet()
        queries.owners().asFlow().conflate().collect { owners ->
            val version = generation.value
            val pending = owners.executeAsList().toSet() + existing
            existing.clear()
            if (pending.isEmpty()) return@collect
            val known = queries.cachedUrls().executeAsList().toMutableSet()
            var failures = 0
            fun failed(e: Exception) {
                failures = if (e is ProviderBusyException) 4 else failures + 1
            }
            for (id in pending) {
                ensureActive()
                if (generation.value != version) break
                val online = source.takeIf { failures < 4 }
                val requests = try { resolve(id, files, online, ::failed) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { continue }
                for ((app, url) in requests) {
                    ensureActive()
                    if (generation.value != version) return@collect
                    if (!known.add(url)) continue
                    try {
                        store.icon(app, url, online.takeIf { failures < 4 }, files, version)
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { failed(e) }
                }
            }
        }
    }
}

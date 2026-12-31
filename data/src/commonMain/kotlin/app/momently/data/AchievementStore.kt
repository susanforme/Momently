package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.momently.data.providers.validSteamAchievementIcon
import app.momently.db.MomentlyDatabase
import app.momently.media.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

val EnrichmentStore.achievementStore: AchievementStore? get() = (this as? SqlEnrichment)?.achievements

data class AchievementTarget(val gameId: String, val title: String, val appId: String, val accountId: String?)
class AchievementPreview internal constructor(
    val target: AchievementTarget,
    internal val previous: GameAchievementSet?,
    val snapshot: GameAchievementSet,
) {
    val newUnlocks = snapshot.items.count { it.unlocked } - previous?.items.orEmpty().count { it.unlocked }
    val changed = previous?.items != snapshot.items || previous.language != snapshot.language
}

internal fun GameAchievementSet.validateIcons() {
    items.forEach { row ->
        require(row.icon?.let { validSteamAchievementIcon(it, appId) } != false)
        require(row.lockedIcon?.let { validSteamAchievementIcon(it, appId) } != false)
    }
}

internal fun MomentlyDatabase.achievementSet(
    gameId: String, account: String, appId: String, language: String, checkedAt: Long,
): GameAchievementSet {
    val rows = steamAchievementsQueries.achievementItems(gameId, account, appId) {
        code, label, details, hidden, icon, lockedIcon, unlocked, time ->
        GameAchievement(code, label, details, hidden == 1L, icon, lockedIcon, unlocked == 1L, time)
    }.executeAsList()
    return GameAchievementSet(account, appId, language, checkedAt, rows)
}

internal fun MomentlyDatabase.saveAchievements(gameId: String, prior: GameAchievementSet?, next: GameAchievementSet) {
    next.validateIcons()
    val q = steamAchievementsQueries
    val (account, appId, language, checkedAt, items) = next
    if (prior == null) q.addSet(gameId, account, appId, language, checkedAt)
    else q.updateSet(language, checkedAt, gameId, account, appId)
    val old = prior?.items.orEmpty().associateBy { it.code }
    for (row in items) if (old[row.code] != row) {
        q.saveAchievement(gameId, account, appId, row.code, row.name, row.description, if (row.hidden) 1L else 0L,
            row.icon, row.lockedIcon, if (row.unlocked) 1L else 0L, row.unlockedAt)
    }
}

class AchievementStore internal constructor(private val db: MomentlyDatabase) {
    private val queries = db.steamAchievementsQueries
    val art = SteamArt(db, this)
    private val iconLocks = Array(4) { Mutex() }

    // An AppID from a pasted store URL has no player identity. Only a confirmed holding binds both.
    private fun activeTargets(): List<AchievementTarget> =
        queries.achievementTargets { id, title, appId, account ->
            AchievementTarget(id, title, appId, account.takeIf { it.length == 17 && it.all { c -> c in '0'..'9' } })
        }.executeAsList().groupBy { it.gameId }.values.flatMap { rows ->
            if (rows.map { it.appId }.distinct().size != 1 || GamePage.Steam.resolve(rows.first().appId) == null)
                emptyList()
            else rows.filter { it.accountId != null }.ifEmpty { rows.take(1) }
        }

    suspend fun targets() = withContext(Dispatchers.IO) { activeTargets() }

    private fun read(gameId: String, account: String, appId: String) =
        queries.setsForGame(gameId).executeAsList().firstOrNull { it.account == account && it.app_id == appId }
            ?.let { db.achievementSet(gameId, account, appId, it.language, it.checked_at) }

    fun observe(gameId: String): Flow<List<GameAchievementSet>> =
        queries.setsForGame(gameId).asFlow().combine(db.steamTitlesQueries.gameSteamIds(gameId).asFlow()) { sets, links ->
            db.transactionWithResult {
                val id = links.executeAsList().singleOrNull()
                sets.executeAsList().filter { it.app_id == id }.map {
                    db.achievementSet(gameId, it.account, it.app_id, it.language, it.checked_at)
                }
            }
        }.distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun preview(
        source: AchievementSource, target: AchievementTarget, account: String, key: String, language: String,
        full: Boolean = false,
    ): AchievementPreview = withContext(Dispatchers.IO) {
        require(target.accountId == null || target.accountId == account)
        val locale = if (language.startsWith("zh", true)) "zh-Hans" else "en"
        val prior = db.transactionWithResult { read(target.gameId, account, target.appId) }
        val known = prior?.items.orEmpty().associateBy { it.code }
        val fresh = source.steamAchievements(account, target.appId, locale, key, known.values.toList(),
            full || prior?.language != locale)
        // Partial responses, removed definitions and resets must not erase earned progress.
        val merged = known.toMutableMap()
        for (item in fresh) {
            val old = known[item.code]
            merged[item.code] = if (old?.unlocked == true) item.copy(unlocked = true,
                unlockedAt = old.unlockedAt ?: item.unlockedAt) else item
        }
        val snapshot = GameAchievementSet(account, target.appId, locale, Clock.System.now().epochSeconds,
            merged.values.sortedBy { it.code })
        snapshot.validateIcons()
        AchievementPreview(target, prior, snapshot)
    }

    suspend fun confirm(selection: List<AchievementPreview>) = withContext(Dispatchers.IO) {
        require(selection.isNotEmpty())
        val context = currentCoroutineContext()
        db.transaction {
            val targets = activeTargets().toSet()
            for (row in selection) {
                context.ensureActive()
                val (account, appId) = row.snapshot
                val id = row.target.gameId
                if (row.target !in targets || read(id, account, appId) != row.previous) throw ImportChangedException()
                db.saveAchievements(id, row.previous, row.snapshot)
            }
        }
    }

    suspend fun icon(
        appId: String, url: String, source: AchievementSource?, files: SteamIconFiles? = null,
        version: Long = art.generation.value,
    ): ByteArray? = withContext(Dispatchers.IO) {
        require(validSteamAchievementIcon(url, appId))
        iconLocks[url.hashCode().mod(iconLocks.size)].withLock {
            queries.readIcon(url).executeAsOneOrNull()?.let { return@withLock it }
            if (version != art.generation.value) return@withLock null
            val bytes = files?.readIcon(appId, url) ?: source?.achievementIcon(appId, url) ?: return@withLock null
            require(bytes.size in 1..512 * 1024)
            val image = inspectArtwork(bytes)
            require(image.width <= 1024 && image.height <= 1024)
            artworkWrites.withLock {
                ensureActive()
                if (version == art.generation.value) queries.saveIcon(url, bytes)
            }
            bytes
        }
    }
}

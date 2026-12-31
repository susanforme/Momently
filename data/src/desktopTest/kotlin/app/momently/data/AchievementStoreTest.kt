package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.encoding.Base64
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class AchievementStoreTest {
    private val account = "76561198000000001"
    private val other = "76561198000000002"
    private val key = "aB01".repeat(8)
    private val iconUrl = "https://shared.fastly.steamstatic.com/community_assets/images/apps/620/JUMP.png"
    private val png = Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=")
    private val locked = GameAchievement("JUMP", "Jump", "Jump over the wall", false, iconUrl, null, false, null)
    private val earned = locked.copy(unlocked = true, unlockedAt = 1700000000L)

    private inner class Steam(var rows: List<GameAchievement>) : AchievementSource {
        var icons = 0
        val requests = mutableListOf<Pair<String, Boolean>>()
        override suspend fun achievementAccount() = account
        override suspend fun steamAchievements(
            accountId: String, appId: String, language: String, key: String,
            known: List<GameAchievement>, refreshSchema: Boolean,
        ): List<GameAchievement> {
            requests += language to refreshSchema
            return rows
        }
        override suspend fun achievementIcon(appId: String, url: String): ByteArray {
            assertEquals("620", appId)
            assertEquals(iconUrl, url)
            icons++
            return png
        }
    }

    private val MediaLibrary.store get() = checkNotNull(enrichment.achievementStore)

    private fun database(block: suspend (Path) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("steam-achievements")
        try { block(root.resolve("library.db")) } finally { root.toFile().deleteRecursively() }
    }

    private suspend fun <T> Path.open(block: suspend MediaLibrary.() -> T): T {
        val library = openMediaLibrary(this)
        return try { library.block() } finally { library.close() }
    }

    @Test fun sameGameKeepsSeparateAccountsAndOnlyConfirmedProgressSurvivesRestart() = database { path ->
        val snapshot = path.open {
            val first = StoreGame(GameStore.STEAM, account, "620", "Portal 2", 120)
            val second = first.copy(accountId = other)
            val ids = games.confirmStoreGames(games.previewStoreGames(listOf(first, second)))
            val id = ids.distinct().single()
            val targets = store.targets().associateBy { it.accountId }
            assertEquals(2, targets.size)
            val source = Steam(listOf(earned))
            assertFailsWith<IllegalArgumentException> {
                store.preview(source, targets.getValue(account), other, key, "en")
            }
            assertTrue(source.requests.isEmpty())
            val a = store.preview(source, targets.getValue(account), account, key, "en")
            source.rows = listOf(locked)
            val b = store.preview(source, targets.getValue(other), other, key, "en")
            assertEquals(1, a.newUnlocks)
            assertEquals(0, b.newUnlocks)
            assertTrue(store.observe(id).first().isEmpty())
            store.confirm(listOf(a, b))
            val committed = store.observe(id).first()
            assertEquals(listOf(a.snapshot, b.snapshot), committed)
            source.rows = listOf(earned)
            assertEquals(1, store.preview(source, b.target, other, key, "en").newUnlocks)
            id to committed
        }
        path.open { assertEquals(snapshot.second, store.observe(snapshot.first).first()) }
    }

    @Test fun stalePreviewAndChangedLinkRejectTheEntireBatch() = database { path ->
        path.open {
            val a = games.saveGame(null, GameDraft("Portal 2"), GamePage.Steam.resolve("620"))
            val b = games.saveGame(null, GameDraft("Portal"), GamePage.Steam.resolve("400"))
            val targets = store.targets().associateBy { it.gameId }
            val source = Steam(listOf(earned))
            val first = store.preview(source, targets.getValue(a), account, key, "en")
            source.rows = listOf(locked.copy(icon = null))
            val second = store.preview(source, targets.getValue(b), account, key, "en")
            val ref = MediaRef(MediaKind.GAME, b)
            enrichment.unlink(ref, ProviderId.STEAM)
            assertFailsWith<ImportChangedException> { store.confirm(listOf(first, second)) }
            assertTrue(store.observe(a).first().isEmpty())
            assertTrue(store.observe(b).first().isEmpty())
            source.rows = listOf(locked)
            val replacement = store.preview(source, first.target, account, key, "en")
            store.confirm(listOf(replacement))
            assertFailsWith<ImportChangedException> { store.confirm(listOf(first)) }
            assertEquals(listOf(replacement.snapshot), store.observe(a).first())
        }
    }

    @Test fun manualAppIdSupportsRefreshWithoutCreatingAHoldingOrReversingAnUnlock() = database { path ->
        path.open {
            val draft = GameDraft("My puzzle", notes = "Keep this", rating = 15)
            val id = games.saveGame(null, draft, GamePage.Steam.resolve("620"))
            val target = store.targets().single()
            assertNull(target.accountId)
            val source = Steam(listOf(earned.copy(unlockedAt = null)))
            suspend fun update(language: String, full: Boolean = false): AchievementPreview {
                val preview = store.preview(source, target, account, key, language, full)
                store.confirm(listOf(preview))
                return preview
            }
            assertNull(update("en").snapshot.items.single().unlockedAt)
            source.rows = listOf(earned)
            val dated = update("en")
            assertEquals(0, dated.newUnlocks)
            assertEquals(earned, dated.snapshot.items.single())
            source.rows = listOf(locked.copy(name = "跳跃"))
            val translated = update("zh-CN")
            assertEquals(earned.copy(name = "跳跃"), translated.snapshot.items.single())
            source.rows = emptyList()
            assertFalse(update("zh", full = true).changed)
            assertEquals(listOf("en" to true, "en" to false, "zh-Hans" to true, "zh-Hans" to true), source.requests)
            assertEquals(translated.snapshot.items, store.observe(id).first().single().items)
            val game = games.games.first().single()
            assertTrue(game.holdings.isEmpty())
            assertEquals(draft, game.details)
        }
    }

    @Test fun manualCacheCleanupDeletesOnlyIconBytesAndOfflineReadsDoNotDownload() = database { path ->
        val source = Steam(listOf(earned))
        val id = path.open {
            val id = games.saveGame(null, GameDraft("Portal 2"), GamePage.Steam.resolve("620"))
            store.confirm(listOf(store.preview(source, store.targets().single(), account, key, "en")))
            assertNull(store.icon("620", iconUrl, null))
            assertContentEquals(png, store.icon("620", iconUrl, source))
            assertContentEquals(png, store.icon("620", iconUrl, source))
            assertEquals(1, source.icons)
            assertEquals(png.size.toLong(), enrichment.artworkUsage().downloads)
            id
        }
        path.open {
            assertContentEquals(png, store.icon("620", iconUrl, null))
            assertFailsWith<IllegalArgumentException> { store.icon("400", iconUrl, source) }
            enrichment.clearCache()
            assertEquals(0L, enrichment.artworkUsage().downloads)
            assertNull(store.icon("620", iconUrl, null))
            assertEquals(1, source.icons)
            assertEquals(earned, store.observe(id).first().single().items.single())
        }
    }

    @Test fun journalRestoreKeepsManualLinksAndUnlocksButExcludesKeysAndCachedIcons() = database { path ->
        val (id, snapshot, json) = path.open {
            val id = games.saveGame(null, GameDraft("Portal 2"), GamePage.Steam.resolve("620"))
            val source = Steam(listOf(earned))
            val row = store.preview(source, store.targets().single(), account, key, "en")
            store.confirm(listOf(row))
            store.icon("620", iconUrl, source)
            val json = backup.exportJson()
            assertFalse(key in json)
            assertFalse(Base64.encode(png) in json)
            assertTrue(earned.code in json)
            Triple(id, row.snapshot, json)
        }
        path.resolveSibling("restored.db").open {
            assertTrue(backup.preview(json).canRestore)
            assertFailsWith<IllegalArgumentException> {
                backup.preview(json.replace("shared.fastly.steamstatic.com", "example.org"))
            }
            backup.restore(json)
            assertEquals(listOf(snapshot), store.observe(id).first())
            assertEquals("620", store.targets().single().appId)
            assertNull(store.icon("620", iconUrl, null))
        }
    }
}

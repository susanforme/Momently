package app.momently.data

import app.momently.media.*
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.io.encoding.Base64
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class SteamArtTest {
    private val png = Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=")
    private val base = "https://shared.steamstatic.com/community_assets/images/apps/620/"
    private val sample = PlatformSnapshot(PlatformSource.STEAM, "Steam", "76561198000000001", "620", "Example",
        listOf(PlatformAward("A", "One", true, 12345), PlatformAward("B", "Two", false),
            PlatformAward("C", "Secret", false, hidden = true)), holdingId = "620")
    private val metadata = mapOf("A" to SteamIcons(base + "a.png", null), "B" to SteamIcons(null, base + "b.png"),
        "C" to SteamIcons(null, base + "secret.png"))
    private val MediaLibrary.store get() = checkNotNull(enrichment.achievementStore)

    private inner class Online : AchievementSource, SteamIconSource {
        var definitions = 0
        val requested = mutableListOf<String>()
        override suspend fun steamIcons(appId: String): Map<String, SteamIcons> {
            assertEquals("620", appId)
            definitions++
            return metadata
        }
        override suspend fun achievementIcon(appId: String, url: String): ByteArray {
            requested.add(url)
            return png
        }
        override suspend fun achievementAccount() = error("No player lookup")
        override suspend fun steamAchievements(
            accountId: String, appId: String, language: String, key: String, known: List<GameAchievement>, refreshSchema: Boolean,
        ): List<GameAchievement> = error("No key or player requests")
    }

    private fun library(test: suspend CoroutineScope.(suspend () -> MediaLibrary) -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("steam-library")
        try {
            test { openMediaLibrary(folder.resolve("games.db")) }
        } finally { folder.toFile().deleteRecursively() }
    }

    private suspend fun MediaLibrary.save(): String {
        val store = checkNotNull(enrichment.clientProgress)
        return store.confirm(store.review(listOf(sample)), mapOf(sample.identity to null)).single()
    }

    private suspend fun MediaLibrary.waitForImages() = withTimeout(10000) {
        while (enrichment.artworkUsage().downloads != png.size * 2L) delay(20)
    }

    @Test fun alreadySavedLocalProgressBackfillsOnceAndSurvivesOfflineRestartUntilCleared() = library { open ->
        val initial = open()
        val id = initial.save()
        initial.close()
        val online = Online()
        val library = open()
        val job = launch { library.store.art.maintain(null, online) }
        try { library.waitForImages() } finally { job.cancelAndJoin(); library.close() }
        assertEquals(1, online.definitions)
        assertEquals(setOf(base + "a.png", base + "b.png"), online.requested.toSet())
        val offline = open()
        try {
            val urls = offline.store.art.links("620").first()
            assertEquals(mapOf(("A" to true) to base + "a.png", ("B" to false) to base + "b.png"), urls)
            assertEquals(2, offline.store.art.resolve(id, null, online).size)
            assertEquals(1, online.definitions)
            assertTrue(offline.store.art.links("400").first().isEmpty())
            for (url in urls.values) assertContentEquals(png, offline.store.icon("620", url, null))
            offline.enrichment.clearCache()
            for (url in urls.values) assertNull(offline.store.icon("620", url, null))
            assertEquals(sample, offline.enrichment.clientProgress!!.observe(id).first().single())
        } finally { offline.close() }
    }

    @Test fun newImportUsesLocalBytesBeforeCdnAndOnlyFetchesTheMissingDefinition() = library { open ->
        val library = open()
        val online = Online()
        val local = object : SteamIconFiles {
            override fun definitions(appId: String) = metadata.filterKeys { it != "B" }
            override fun readIcon(appId: String, url: String) = png.takeIf { url == base + "a.png" }
        }
        val job = launch { library.store.art.maintain(local, online) }
        try {
            val store = library.enrichment.clientProgress!!
            val plan = store.review(listOf(sample))
            assertTrue(library.store.art.links("620").first().isEmpty())
            store.confirm(plan, mapOf(sample.identity to null))
            library.waitForImages()
        } finally { job.cancelAndJoin(); library.close() }
        assertEquals(listOf(base + "b.png"), online.requested)
    }

    @Test fun version47KeepsProgressAndBackfillsWithoutAPlayerFile() = runBlocking {
        val root = Files.createTempDirectory("steam-upgrade")
        val path = root.resolve("library.db")
        try {
            val old = openMediaLibrary(path)
            val id = try { old.save() } finally { old.close() }
            DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
                db.createStatement().use { sql ->
                    sql.execute("DROP TABLE steam_achievement_art")
                    sql.execute("PRAGMA user_version = 47")
                }
            }
            val current = openMediaLibrary(path)
            try {
                val urls = current.store.art.resolve(id, null, Online())
                assertEquals(setOf(base + "a.png", base + "b.png"), urls.map { it.second }.toSet())
                assertEquals(sample, current.enrichment.clientProgress!!.observe(id).first().single())
            } finally { current.close() }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun clearingDoesNotRefillOldIconsWhenAnotherAchievementUnlocks() = library { open ->
        val library = open()
        val source = Online()
        try {
            val id = library.save()
            val urls = library.store.art.resolve(id, null, source)
            for ((app, url) in urls) library.store.icon(app, url, source)
            library.enrichment.clearCache()
            val progress = library.enrichment.clientProgress!!
            val earned = sample.copy(awards = listOf(PlatformAward("B", "Two", true)))
            progress.confirm(progress.review(listOf(earned)), mapOf(earned.identity to id))
            val next = object : AchievementSource by source, SteamIconSource {
                override suspend fun steamIcons(appId: String) = mapOf("B" to SteamIcons(base + "new.png", null))
            }
            val job = launch { library.store.art.maintain(null, next) }
            try {
                withTimeout(5000) { while (library.store.icon("620", base + "new.png", null) == null) delay(10) }
            } finally { job.cancelAndJoin() }
            assertNull(library.store.icon("620", base + "a.png", null))
            assertEquals(png.size.toLong(), library.enrichment.artworkUsage().downloads)
        } finally { library.close() }
    }

    @Test fun manualCleanupInvalidatesOutstandingDownloads() = library { open ->
        val library = open()
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val source = object : AchievementSource by Online() {
            override suspend fun achievementIcon(appId: String, url: String): ByteArray {
                started.complete(Unit)
                finish.await()
                return png
            }
        }
        try {
            val fetch = async { library.store.icon("620", base + "a.png", source) }
            withTimeout(5000) { started.await() }
            library.enrichment.clearCache()
            finish.complete(Unit)
            fetch.await()
            assertNull(library.store.icon("620", base + "a.png", null))
        } finally { finish.complete(Unit); library.close() }
    }
}

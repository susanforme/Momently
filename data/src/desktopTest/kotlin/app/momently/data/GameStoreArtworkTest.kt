package app.momently.data

import app.momently.data.providers.OnlineMetadata
import app.momently.data.providers.SteamPosterSource
import app.momently.data.providers.SteamPosters
import app.momently.data.providers.checkedCoverUrl
import app.momently.data.providers.parseStoreFile
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.sql.DriverManager
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class GameStoreArtworkTest {
    private val steam = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/620/library_600x900.jpg"
    private val epic = "https://cdn1.epicgames.com/offer/island/Island_Tall_1200x1600.jpg"
    private val jpeg = ByteArrayOutputStream().apply {
        ImageIO.write(BufferedImage(32, 48, BufferedImage.TYPE_INT_RGB), "jpg", this)
    }.toByteArray()

    private fun libraryTest(test: suspend MediaLibrary.(CoverBatch, MetadataService) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("game-cover")
        val library = openMediaLibrary(root.resolve("db"))
        val service = OnlineMetadata(null) {
            HttpClient(MockEngine { request ->
                assertTrue(request.url.toString() in setOf(steam, epic))
                assertNull(request.headers[HttpHeaders.Authorization])
                assertNull(request.headers["x-webapi-key"])
                respond(jpeg, headers = headersOf(HttpHeaders.ContentType, "image/jpeg"))
            })
        }
        try {
            library.test(checkNotNull(library.enrichment.coverBatch), service)
        } finally {
            service.close()
            library.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test fun confirmedSteamImportUsesLibraryArtWithoutAnIconOrAccountCredentials() = libraryTest { batch, service ->
        val game = StoreGame(GameStore.STEAM, "local", "620", "Portal 2")
        val preview = games.previewStoreGames(listOf(game))
        assertTrue(batch.scan().isEmpty())
        val id = games.confirmStoreGames(preview).single()
        val offer = batch.scan().single()
        assertEquals(MediaRef(MediaKind.GAME, id), offer.ref)
        assertEquals(GameStore.STEAM, offer.store)
        assertEquals(steam, offer.address)
        val image = batch.preview(offer, service)
        batch.cache(offer, image)
        assertTrue(batch.scan().isEmpty())
        assertContentEquals(jpeg, enrichment.artwork(offer.ref).first()?.bytes)
        assertFalse(backup.exportJson(includeArtwork = true).contains("steamstatic.com"))
        enrichment.clearCache()
        assertEquals(steam, batch.scan().single().address)
        enrichment.unlink(offer.ref, ProviderId.STEAM)
        assertNull(enrichment.artwork(offer.ref).first())
        assertFailsWith<CoverChanged> { batch.cache(offer, image) }
    }

    @Test fun oldSteamDownloadsMoveOutOfReclaimableStorageAndStayUntilExplicitCleanup() = runBlocking {
        val root = Files.createTempDirectory("steam-artwork")
        val database = root.resolve("library.db")
        val saved = root.resolve("library.db.originals/saved-images")
        val cache = root.resolve("library.db.cache")
        suspend fun <T> open(block: suspend MediaLibrary.() -> T): T {
            val library = openMediaLibrary(database)
            return try { library.block() } finally { library.close() }
        }
        try {
            val ref = open {
                val ref = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("Portal 2")))
                enrichment.link(ref, checkNotNull(GamePage.Steam.resolve("620")))
                val image = inspectArtwork(jpeg, ArtworkSource.STEAM, steam)
                assertFailsWith<IllegalArgumentException> {
                    enrichment.setArtwork(ref, image.copy(expiresAtMillis = 1))
                }
                enrichment.setArtwork(ref, image.copy(expiresAtMillis = artworkNow() + 60_000))
                assertContentEquals(jpeg, enrichment.thumbnail(ref) { jpeg }.first()?.bytes)
                ref
            }
            // Recreate a legacy, indexed download with a finite cache deadline.
            val file = Files.list(saved).use { it.findFirst().get() }
            val legacy = Files.createDirectories(cache.resolve("downloads")).resolve(file.fileName)
            Files.move(file, legacy)
            DriverManager.getConnection("jdbc:sqlite:$database").use { connection ->
                connection.createStatement().use {
                    it.executeUpdate("UPDATE artwork_cache SET expires_at = ${artworkNow() + 60_000}")
                }
            }
            open {
                assertContentEquals(jpeg, Files.readAllBytes(file))
                assertFalse(Files.exists(legacy))
                assertContentEquals(jpeg, enrichment.thumbnail(ref) { error("Existing preview") }.first()?.bytes)
                assertEquals(ArtworkUsage(0, jpeg.size.toLong(), jpeg.size.toLong()), enrichment.artworkUsage())
                assertFalse(backup.exportJson(includeArtwork = true).contains("steamstatic.com"))
            }
            cache.toFile().deleteRecursively()
            open {
                assertContentEquals(jpeg, enrichment.artwork(ref).first()?.bytes)
                assertTrue(checkNotNull(enrichment.coverBatch).scan().isEmpty())
                assertContentEquals(jpeg, enrichment.thumbnail(ref) { checkNotNull(it.bytes) }.first()?.bytes)
                enrichment.clearCache()
                assertFalse(Files.exists(file))
                assertNull(enrichment.artwork(ref).first()?.bytes)
                assertEquals(ArtworkUsage(0, 0, 0), enrichment.artworkUsage())
                assertEquals(steam, checkNotNull(enrichment.coverBatch).scan().single().address)
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test fun aSteamRelinkInvalidatesTheOldImageAndProtectsAnInterveningManualCover() = libraryTest { batch, service ->
        val page = checkNotNull(GamePage.Steam.resolve("620"))
        val wiki = MetadataCandidate(ProviderId.WIKIDATA, "Q42", "Island", "", "en", "https://www.wikidata.org/wiki/Q42")
        val ref = MediaRef(MediaKind.GAME, games.saveGame(null, GameDraft("Island"), wiki))
        enrichment.linkGamePage(ref, wiki.externalId, null, page)
        val offer = batch.scan().single()
        val image = batch.preview(offer, service)
        batch.cache(offer, image)
        enrichment.linkGamePage(ref, wiki.externalId, page, checkNotNull(GamePage.Steam.resolve("621")))
        assertNull(enrichment.artwork(ref).first())
        assertFailsWith<CoverChanged> { batch.cache(offer, image) }
        enrichment.link(ref, page)
        val newer = batch.scan().single()
        enrichment.setArtwork(ref, inspectArtwork(jpeg))
        assertFailsWith<CoverChanged> { batch.cache(newer, image) }
        assertEquals(CoverIssue.Protected, batch.scan().single().issue)
        assertEquals(ArtworkSource.FILE, enrichment.artwork(ref).first()?.source)
    }

    @Test fun epicMetadataPrefersPortraitAndNeverAcceptsCredentialsOrAnUnrelatedImage() = libraryTest { batch, service ->
        val input = """{"app_name":"app","metadata":{"namespace":"island","id":"edition","keyImages":[
            {"type":"DieselStoreFrontTall","url":"$epic?token=private"},
            {"type":"OfferImageWide","url":"https://cdn1.epicgames.com/offer/island/Wide.jpg"},
            {"type":"DieselStoreFrontTall","url":"$epic"}]}}"""
        val game = parseStoreFile(GameStore.EPIC, "profile", input).games.single()
        assertEquals(epic, game.iconUrl)
        games.confirmStoreGames(games.previewStoreGames(listOf(game)))
        val offer = batch.scan().single()
        assertEquals(GameStore.EPIC, offer.store)
        val image = batch.preview(offer, service)
        batch.cache(offer, image)
        assertEquals(ArtworkSource.EPIC, enrichment.artwork(offer.ref).first()?.source)
        assertTrue(batch.scan().isEmpty())
        val other = epic.replace("Tall", "Other")
        assertFailsWith<IllegalArgumentException> { enrichment.setArtwork(offer.ref, image.copy(url = other)) }
        enrichment.clearCache()
        val expired = batch.scan().single()
        games.confirmStoreGames(games.previewStoreGames(listOf(game.copy(iconUrl = other))))
        assertFailsWith<CoverChanged> { batch.cache(expired, image) }
        assertEquals(other, batch.scan().single().address)
    }

    @Test fun storefrontAddressesCannotRedirectArtworkRequestsToAnotherHostOrPath() {
        listOf(steam.replace("620", "0"), steam.replace("620", "../620"),
            steam.replace("fastly", "other"), "$steam?token=secret").forEach {
            assertFailsWith<IllegalArgumentException> { checkedCoverUrl(ArtworkSource.STEAM, it) }
        }
        listOf(epic.replace("com/", "com.example/"), epic.replace("/offer/", "/../"),
            "$epic?key=private", epic.replace("https:", "http:")).forEach {
            assertFailsWith<IllegalArgumentException> { checkedCoverUrl(ArtworkSource.EPIC, it) }
            assertFailsWith<IllegalArgumentException> { StoreGame(GameStore.EPIC, "a", "ns:item", "Game", iconUrl = it) }
        }
    }

    @Test fun posterLanguagePrefersTheStoreCapsuleAndKeepsBothFilesAcrossRestart() = runBlocking {
        val root = Files.createTempDirectory("steam-languages")
        val path = root.resolve("library.db")
        val chinese = steam.replace(".jpg", "_schinese.jpg")
        var lookups = 0
        var images = 0
        val api = OnlineMetadata(null) {
            HttpClient(MockEngine { request ->
                assertNull(request.headers[HttpHeaders.Authorization])
                assertNull(request.headers["x-webapi-key"])
                if (request.url.host == "api.steampowered.com") {
                    val input = request.url.parameters["input_json"].orEmpty()
                    assertTrue(input.contains("\"language\":\"schinese\""))
                    assertTrue(input.contains("\"appid\":620"))
                    lookups++
                    respond("""{"response":{"store_items":[{"appid":620,"success":1,
                        "assets":{"library_capsule":"library_600x900_schinese.jpg"}}]}}""",
                        headers = headersOf(HttpHeaders.ContentType, "application/json"))
                } else {
                    assertEquals(chinese, request.url.toString())
                    images++
                    respond(jpeg, headers = headersOf(HttpHeaders.ContentType, "image/jpeg"))
                }
            })
        }
        try {
            val db = openMediaLibrary(path)
            val ref = try {
                val id = db.games.saveGame(null, GameDraft("Example"), GamePage.Steam.resolve("620"))
                val ref = MediaRef(MediaKind.GAME, id)
                db.enrichment.setArtwork(ref, inspectArtwork(jpeg, ArtworkSource.STEAM, steam))
                val batch = checkNotNull(db.enrichment.coverBatch)
                batch.localizeSteam(ref, "en", api) { fail("Already in English") }
                batch.localizeSteam(ref, "zh-Hans", api) { assertEquals(chinese, it.url) }
                assertEquals(chinese, db.enrichment.artwork(ref).first()?.url)
                assertEquals(chinese, api.chinesePoster("620"))
                assertEquals(1, lookups)
                assertEquals(1, images)
                ref
            } finally { db.close() }
            val reopened = openMediaLibrary(path)
            try {
                val store = reopened.enrichment
                val batch = checkNotNull(store.coverBatch)
                for ((locale, url) in listOf("en" to steam, "zh-CN" to chinese)) {
                    batch.localizeSteam(ref, locale, null) { assertContentEquals(jpeg, it.bytes) }
                    assertEquals(url, store.artwork(ref).first()?.url)
                    assertEquals(jpeg.size * 2L, store.artworkUsage().downloads)
                }
                store.clearCache()
                assertEquals(0L, store.artworkUsage().downloads)
                assertEquals(chinese, batch.scan().single().address)
            } finally { reopened.close() }
        } finally { api.close(); root.toFile().deleteRecursively() }
    }

    @Test fun manualCoverSelectedWhileLocalizingAlwaysWins() = libraryTest { batch, service ->
        val id = games.saveGame(null, GameDraft("Example"), GamePage.Steam.resolve("620"))
        val ref = MediaRef(MediaKind.GAME, id)
        val chinese = steam.replace(".jpg", "_schinese.jpg")
        enrichment.setArtwork(ref, inspectArtwork(jpeg, ArtworkSource.STEAM, steam))
        val online = object : MetadataService by service, SteamPosterSource {
            override suspend fun chinesePoster(appId: String) = chinese
            override suspend fun download(source: ArtworkSource, url: String) =
                inspectArtwork(jpeg, source, url).copy(expiresAtMillis = Long.MAX_VALUE)
        }
        batch.localizeSteam(ref, "zh", online) { enrichment.setArtwork(ref, inspectArtwork(jpeg)) }
        assertEquals(ArtworkSource.FILE, enrichment.artwork(ref).first()?.source)
        batch.localizeSteam(ref, "zh", online) { fail("Manual artwork is protected") }
    }

    @Test fun ignoresAnotherAppAndUntrustedOrMissingLocalizedCapsules() = runBlocking {
        for ((id, file) in listOf(621 to "library_600x900_schinese.jpg", 620 to "library_600x900.jpg",
            620 to "https://example.org/library_600x900_schinese.jpg")) {
            val posters = SteamPosters { _, _ ->
                """{"response":{"store_items":[{"appid":$id,"success":1,"assets":{"library_capsule":"$file"}}]}}"""
            }
            assertNull(posters.chinese("620"))
        }
    }
}

package app.momently.data

import app.momently.data.providers.OnlineMetadata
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
}

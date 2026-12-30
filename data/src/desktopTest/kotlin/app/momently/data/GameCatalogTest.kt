package app.momently.data

import app.momently.data.providers.*
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.*

class GameCatalogTest {
    private val token = "test-key-value"
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun rawgDetailsHaveSeparateIdentityAndDoNotGuessBetweenPlatforms() = runTest {
        HttpClient(MockEngine { request ->
            assertEquals("api.rawg.io", request.url.host)
            assertEquals(token, request.url.parameters["key"])
            assertNull(request.headers[HttpHeaders.Authorization])
            if (request.url.encodedPath == "/api/games") {
                assertEquals("Ocean", request.url.parameters["search"])
                respond("""{"results":[{"id":9,"slug":"ocean","name":"Ocean"},{"id":"../","name":"Other"}]}""", headers = json)
            } else {
                assertEquals("/api/games/9", request.url.encodedPath)
                respond("""{"id":9,"name":"Ocean","name_original":"Sea","released":"2024-09-26",
                    "developers":[{"name":"A"}],"publishers":[{"name":"B"}],"genres":[{"name":"Puzzle"}],
                    "platforms":[{"platform":{"name":"PC"}},{"platform":{"name":"Switch"}}]}""", headers = json)
            }
        }).use { http ->
            val client = GameCatalogClient { http }
            val result = client.search(GameCatalog.RAWG, "Ocean", token).single()
            assertEquals("https://rawg.io/games/ocean", result.identity.page)
            val detail = client.details(result.identity, token)
            assertEquals("Sea", detail.original)
            assertEquals("A", detail.developer)
            val draft = GameDraft("My title", publisher = "Local")
            assertEquals(mapOf(GameFact.GENRE to "Puzzle", GameFact.DEVELOPER to "A", GameFact.RELEASE to "2024-09-26"),
                detail.missingIn(draft))
        }
    }

    @Test
    fun igdbUsesExistingSlugAndBearerWithoutSendingSecretsToSearch() = runTest {
        HttpClient(MockEngine { request ->
            assertEquals("api.igdb.com", request.url.host)
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("Bearer $token", request.headers[HttpHeaders.Authorization])
            assertEquals("client-id", request.headers["Client-ID"])
            assertFalse(token in request.url.toString())
            val body = request.body.toByteArray().decodeToString()
            assertTrue("where slug = \"ocean\"" in body)
            assertFalse("Secret local" in body)
            respond("""[{"id":6,"name":"Ocean","slug":"wrong"},{"id":5,"name":"Ocean","slug":"ocean",
                "platforms":[{"name":"PC"}],"version_title":"Deluxe","rating":96.3,"rating_count":12,"summary":"Explore.","first_release_date":1704067200,
                "involved_companies":[{"developer":true,"company":{"name":"A"}},
                    {"publisher":true,"company":{"name":"B"}}]}]""", headers = json)
        }).use { http ->
            val item = GameCatalogClient { http }.search(GameCatalog.IGDB, "Secret local", token, "client-id",
                page = GamePage.Igdb.resolve("ocean")).single()
            assertEquals("Deluxe", item.edition)
            assertEquals(96, item.scoreTenths)
            assertEquals("Explore.", item.overview)
            assertEquals("9.6", item.missingIn(GameDraft("Game", rating = 0))[GameFact.SCORE])
            assertEquals("2024-01-01", item.released.toString())
            assertEquals("A", item.developer)
            assertEquals("B", item.publisher)
            assertEquals("PC", item.platforms.single())
        }
    }

    @Test
    fun gridLookupUsesSteamIdAndOnlyReturnsSafeArtistCreditedAssets() = runTest {
        HttpClient(MockEngine { request ->
            assertEquals("www.steamgriddb.com", request.url.host)
            assertEquals("Bearer $token", request.headers[HttpHeaders.Authorization])
            assertFalse(token in request.url.toString())
            val path = request.url.encodedPath
            if (path == "/api/v2/games/steam/400") {
                respond("""{"success":true,"data":{"id":7,"name":"Portal"}}""", headers = json)
            } else {
                val category = GridRole.entries.single { path == "/api/v2/${it.route}/game/7" }
                assertEquals("false", request.url.parameters["nsfw"])
                val asset = mapOf("grids" to "grid", "heroes" to "hero", "logos" to "logo", "icons" to "icon")
                val url = "https://cdn2.steamgriddb.com/${asset.getValue(category.route)}/abc123.png"
                respond("""{"success":true,"data":[
                    {"id":4,"url":"$url","width":600,"height":900,"author":{"name":"Artist"}},
                    {"id":5,"url":"$url?token=danger"},{"id":6,"url":"https://example.org/secret"},
                    {"id":7,"url":"$url","nsfw":true}]}""", headers = json)
            }
        }).use { http ->
            val client = GameCatalogClient { http }
            val identity = client.search(GameCatalog.GRID, "Secret title", token, page = GamePage.Steam.resolve("400")).single().identity
            GridRole.entries.forEach { role ->
                val image = client.images(identity, role, token).single()
                assertEquals("Artist", image.author)
                assertEquals(600, image.width)
                assertEquals(role, image.role)
                assertFalse(image.canPersist)
            }
        }
    }

    @Test
    fun rejectsCredentialFailuresAndNeverExposesAuthenticatedUrlInErrors() = runTest {
        var code = 401
        HttpClient(MockEngine { request ->
            if (code == 0) error(request.url.toString())
            respond("Denied", HttpStatusCode.fromValue(code))
        }) { followRedirects = false }.use { http ->
            val client = GameCatalogClient { http }
            suspend fun query() = client.search(GameCatalog.RAWG, "Ocean", token)
            assertFailsWith<ProviderAccessException> { query() }
            code = 429
            assertFailsWith<ProviderBusyException> { query() }
            for (failure in listOf(302, 0)) {
                code = failure
                val error = assertFailsWith<IllegalStateException> { query() }
                // Coroutine stack recovery can chain a second copy of the same sanitized exception.
                generateSequence<Throwable>(error) { it.cause }.forEach {
                    assertEquals("Game catalog unavailable", it.message)
                }
                assertFalse(token in error.stackTraceToString())
            }
        }
    }

    @Test
    fun licensedMobyDataOnlyFillsChosenEmptyFieldsAndTracksOriginsAfterReopen() = runTest {
        val client = GameCatalogClient { error("No network allowed") }
        val item = client.search(GameCatalog.MOBY, """{"games":[{"game_id":7,"title":"Retro",
            "platforms":[{"platform_name":"Amiga","first_release_date":"1990"}],
            "genres":[{"genre_name":"Sports"}]}]}""", "").single()
        assertNull(item.released)
        val directory = Files.createTempDirectory("game-catalog")
        val path = directory.resolve("library.db")
        try {
            val db = openMediaLibrary(path)
            val original = GameDraft("My title", rating = 17, favorite = true, notes = "Personal")
            val id: String
            try {
                val games = db.games
                id = games.saveGame(null, original)
                val before = games.games.first().single()
                val store = checkNotNull(games.catalog)
                assertTrue(store.origins(id).first().isEmpty())
                games.saveGame(id, original.copy(genre = "Handwritten"))
                assertFailsWith<IllegalStateException> { store.fill(before, item, setOf(GameFact.GENRE)) }
                val updated = games.games.first().single()
                assertFailsWith<IllegalArgumentException> { store.fill(updated, item, setOf(GameFact.GENRE)) }
                store.fill(updated, item, setOf(GameFact.PLATFORM))
            } finally { db.close() }
            val reopened = openMediaLibrary(path)
            try {
                assertEquals(original.copy(genre = "Handwritten", platform = "Amiga"), reopened.games.games.first().single().details)
                val origin = checkNotNull(reopened.games.catalog).origins(id).first().single()
                assertEquals(GameFact.PLATFORM, origin.field)
                assertEquals(item.identity, origin.identity)
                assertEquals("Retro", origin.originalTitle)
                assertTrue(origin.savedAtMillis > 0)
            } finally { reopened.close() }
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test
    fun searchesOfficialStoresWithoutLeakingExtraQueryParameters() {
        for (store in GameStore.entries) {
            val raw = "Hall & Tower?x=y #中文"
            val url = Url(storeBrowseUrl(store, raw))
            assertEquals(URLProtocol.HTTPS, url.protocol)
            assertEquals(raw, url.parameters[if (store == GameStore.STEAM) "term" else "q"])
            assertNull(url.parameters["x"])
            assertTrue(url.fragment.isEmpty())
        }
    }

    @Test
    fun mobyV2UsesSteamIdentityAndOnlyRequestsHobbyistMetadata() = runTest {
        HttpClient(MockEngine { request ->
            assertEquals("api.mobygames.com", request.url.host)
            assertEquals("/v2/games", request.url.encodedPath)
            assertEquals("400", request.url.parameters["steam_app_id"])
            assertNull(request.url.parameters["title"])
            assertEquals(token, request.headers["api_key"])
            assertFalse(token in request.url.toString())
            respond("""{"games":[{"game_id":11,"title":"Ocean","platforms":[{"platform_id":2,"name":"DOS",
                "release_date":"1992-10-11"}],"developers":[{"name":"Studio"}],"publishers":["Publisher"],
                "genres":[{"name":"Adventure"}]}]}""", headers = json)
        }).use { http ->
            val link = GamePage.Steam.resolve("400")
            val game = GameCatalogClient { http }.search(GameCatalog.MOBY, "Local title", token, page = link).single()
            assertEquals("DOS", game.platforms.single())
            assertEquals("Studio", game.developer)
            assertEquals("Publisher", game.publisher)
            assertEquals("1992-10-11", game.released.toString())
            assertEquals(link, game.matchedPage)
            assertEquals("Data by MobyGames.com", game.identity.credit)
        }
    }

    @Test
    fun linkedSteamLookupUsesNoTitleOrKeyAndRevalidatesBeforeFilling() = runTest {
        val page = requireNotNull(GamePage.Steam.resolve("400"))
        var active = true
        HttpClient(MockEngine { request ->
            val args = request.url.parameters
            assertEquals("www.wikidata.org", request.url.host)
            assertNull(request.headers[HttpHeaders.Authorization])
            assertFalse("Private" in request.url.toString())
            val app = if (active) "400" else "401"
            val value = when {
                args["action"] == "query" -> {
                    assertEquals("haswbstatement:P1733=400", args["srsearch"])
                    """{"query":{"search":[{"ns":0,"title":"Q1"}]}}"""
                }
                args["ids"] == "Q2" -> """{"entities":{"Q2":{"id":"Q2","labels":{"en":{"value":"Studio"}}}}}"""
                else -> """{"entities":{"Q1":{"id":"Q1","type":"item","labels":{"en":{"value":"Ocean"}},
                    "claims":{"P1733":[{"rank":"normal","mainsnak":{"datatype":"external-id","snaktype":"value",
                    "property":"P1733","datavalue":{"type":"string","value":"$app"}}}],
                    "P178":[{"rank":"normal","mainsnak":{"snaktype":"value","property":"P178",
                    "datavalue":{"value":{"id":"Q2"}}}}]}}}}"""
            }
            respond(value, headers = json)
        }).use { http ->
            val client = GameCatalogClient { http }
            val found = client.search(GameCatalog.WIKI, "Private", "", page = page).single()
            val complete = client.wikiDetails(found, "en")
            assertEquals("Studio", complete.developer)
            active = false
            assertFailsWith<IllegalStateException> { client.wikiDetails(found, "en") }
            val folder = Files.createTempDirectory("catalog-stale")
            val db = openMediaLibrary(folder.resolve("game.db"))
            try {
                val id = db.games.saveGame(null, GameDraft("Private"), page)
                val game = db.games.games.first().single()
                db.enrichment.unlink(MediaRef(MediaKind.GAME, id), ProviderId.STEAM)
                assertFailsWith<IllegalStateException> {
                    checkNotNull(db.games.catalog).fill(game, complete, setOf(GameFact.DEVELOPER))
                }
                assertEquals("", db.games.games.first().single().details.developer)
            } finally {
                db.close()
                folder.toFile().deleteRecursively()
            }
        }
    }

    @Test
    fun archiveFactsAndPlatformOwnershipSurviveRestoreWithoutCopyingPersonalData() = runTest {
        val folder = Files.createTempDirectory("catalog-archive")
        val db = openMediaLibrary(folder.resolve("source.db"))
        val copy = openMediaLibrary(folder.resolve("copy.db"))
        try {
            val draft = GameDraft("Lake", platform = "PC", priorMinutes = 35, rating = 0, notes = "Private")
            val id = db.games.saveGame(null, draft)
            val original = db.games.games.first().single()
            val catalog = checkNotNull(db.games.catalog)
            val source = CatalogGame(CatalogIdentity(GameCatalog.IGDB, "3", "lake"), "The Lake",
                overview = "A quiet adventure.", scoreTenths = 95)
            val fields = setOf(GameFact.SCORE, GameFact.OVERVIEW)
            catalog.fill(original, source, fields)
            assertFailsWith<IllegalStateException> {
                catalog.fill(original, source.copy(scoreTenths = 85), fields)
            }
            assertTrue(source.missingIn(draft, catalog.origins(id).first()).isEmpty())
            assertFailsWith<IllegalStateException> { db.games.addPlatform("missing", "Switch", "") }
            assertEquals(original, db.games.games.first().single())
            val console = db.games.addPlatform(id, "Switch", "Cartridge")
            val snapshot = db.backup.exportJson()
            copy.backup.restore(snapshot)
            val facts = checkNotNull(copy.games.catalog).origins(id).first().associate { it.field to it.value }
            assertEquals(mapOf(GameFact.SCORE to "9.5", GameFact.OVERVIEW to source.overview), facts)
            val games = copy.games.games.first().associateBy { it.id }
            assertEquals(original, games[id])
            assertEquals(GameDraft("Lake", "Switch", "Cartridge"), games.getValue(console).details)
            assertEquals(GameRelation(id, console, GameRelationType.OTHER_PLATFORM), copy.games.relations.first().single())
        } finally {
            db.close()
            copy.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun backupPreservesSourceCreditButNeverRestoresUntrustedLinksOrImages() = runTest {
        val folder = Files.createTempDirectory("catalog-round-trip")
        val db = openMediaLibrary(folder.resolve("source.db"))
        val copy = openMediaLibrary(folder.resolve("copy.db"))
        try {
            val id = db.games.saveGame(null, GameDraft("Local"))
            val origin = CatalogIdentity(GameCatalog.RAWG, "75", "rawg-test")
            val candidate = CatalogGame(origin, "Original", developer = "Studio")
            checkNotNull(db.games.catalog).fill(db.games.games.first().single(), candidate, setOf(GameFact.DEVELOPER))
            val snapshot = db.backup.exportJson()
            assertTrue("rawg-test" in snapshot)
            assertFalse("https://" in snapshot)
            assertFailsWith<IllegalArgumentException> {
                copy.backup.restore(snapshot.replace("rawg-test", "../malicious"))
            }
            assertFailsWith<IllegalArgumentException> {
                copy.backup.restore(snapshot.replace("\"RAWG\"", "\"GRID\""))
            }
            assertFailsWith<IllegalArgumentException> {
                copy.backup.restore(snapshot.replace("\"value\":\"Studio\"", "\"value\":\"Other\""))
            }
            assertTrue(copy.games.games.first().isEmpty())
            copy.backup.restore(snapshot)
            val restored = checkNotNull(copy.games.catalog).origins(id).first().single()
            assertEquals("https://rawg.io/games/rawg-test", restored.identity.page)
            assertEquals("Studio", restored.value)
            copy.games.saveGame(id, GameDraft("Local", developer = "Personal"))
            assertFalse("rawg-test" in copy.backup.exportJson())
        } finally {
            db.close()
            copy.close()
            folder.toFile().deleteRecursively()
        }
    }
}

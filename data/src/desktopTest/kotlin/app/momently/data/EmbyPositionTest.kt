package app.momently.data

import app.momently.data.servers.EmbyApi
import app.momently.data.servers.ManagedServers
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.http.content.TextContent
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

class EmbyPositionTest {
    private class Server {
        var version = "4.10.3.0"
        var user = "u"
        var played: Boolean? = true
        var ticks = 0L
        var plays = 3
        var episode = 1
        var sideEffect = false
        var ignored = false
        val posts = mutableListOf<JsonObject>()
        private val json = headersOf(HttpHeaders.ContentType, "application/json")
        private fun item() = """{"Id":"m","ServerId":"s","Type":"Movie","Name":"Film","RunTimeTicks":3600000000,
            "UserData":{"Played":$played,"IsFavorite":true,"PlaybackPositionTicks":$ticks,"PlayCount":$plays}}"""

        val http = HttpClient(MockEngine) {
            engine { addHandler { req ->
                val path = req.url.encodedPath.removePrefix("/emby")
                when (path) {
                    "/Users/AuthenticateByName" -> respond(
                        """{"User":{"Id":"u","Name":"Test","ServerId":"s"},"ServerId":"s","AccessToken":"example"}""",
                        headers = json,
                    )
                    "/System/Info/Public" -> respond("""{"Id":"s","Version":"$version"}""", headers = json)
                    "/Users/u" -> respond("""{"Id":"$user","Name":"Test","ServerId":"s"}""", headers = json)
                    "/Users/u/Views" -> respond("""{"Items":[{"Id":"v","Name":"Films"}]}""", headers = json)
                    "/Users/u/Items" -> respond("""{"Items":[${item()}]}""", headers = json)
                    "/Users/u/Items/m" -> respond(item(), headers = json)
                    "/Users/u/Items/ep" -> respond(
                        """{"Id":"ep","ServerId":"s","Type":"Episode","SeriesId":"show","Name":"Pilot",
                            "RunTimeTicks":3600000000,"ParentIndexNumber":1,"IndexNumber":$episode,
                            "UserData":{"Played":$played,"IsFavorite":true,"PlaybackPositionTicks":$ticks,"PlayCount":$plays}}""",
                        headers = json,
                    )
                    "/Users/u/Items/ep/UserData", "/Users/u/Items/m/UserData" -> {
                        assertEquals(HttpMethod.Post, req.method)
                        val patch = Json.parseToJsonElement((req.body as TextContent).text).jsonObject
                        posts += patch
                        if (!ignored) ticks = patch.getValue("PlaybackPositionTicks").jsonPrimitive.long
                        if (sideEffect) plays++
                        respond("", HttpStatusCode.NoContent)
                    }
                    else -> error("Unexpected path")
                }
            } }
        }
    }

    private class Fixture(val server: Server, val manager: ManagedServers, val profile: ServerProfile) {
        suspend fun review() = manager.compare(profile, manager.bindings(profile).single())
        suspend fun push(review: FavoriteReview) =
            manager.syncField(profile, review, PlaybackField.POSITION, SyncDirection.PUSH)

        suspend fun reject(reason: ServerError, review: FavoriteReview) {
            assertEquals(reason, assertFailsWith<ServerFailure> { push(review) }.reason)
        }
    }

    private fun exercise(block: suspend Fixture.() -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("emby-position")
        val library = openMediaLibrary(directory.resolve("library.db"))
        val server = Server()
        val manager = ManagedServers(library.servers, { EmbyApi(server.http) })
        try {
            val profile = manager.login(ServerKind.EMBY, "Home", "https://example.org", "Test", "fixture")
            val view = manager.views(profile).single()
            val item = manager.preview(profile, view, 0).rows.single()
            manager.importItems(profile, view, listOf(ImportChoice(item.item, null, item)))
            library.movies.setPosition(manager.bindings(profile).single().ref.id, 420000000L)
            Fixture(server, manager, profile).block()
        } finally {
            manager.close()
            server.http.close()
            library.close()
            directory.toFile().deleteRecursively()
        }
    }

    @Test fun positionRequiresOneShotConsentAndPreservesPlayedOnEmptyResponse() = exercise {
        val consent = review()
        assertTrue(consent.embyPositionWrite)
        assertTrue(server.posts.isEmpty())
        push(consent)
        reject(ServerError.STALE, consent)
        assertEquals(420000000L, manager.bindings(profile).single().positionTicks)
        assertEquals(buildJsonObject { put("Played", true); put("PlaybackPositionTicks", 420000000L) }, server.posts.single())
    }

    @Test fun unknownVersionNeverOffersPositionWrite() = exercise {
        server.version = "4.10.3.1"
        val consent = review()
        assertFalse(consent.embyPositionWrite)
        reject(ServerError.UNSUPPORTED, consent)
        assertTrue(server.posts.isEmpty())
    }

    @Test fun preflightRejectsChangedVersionAccountAndWatchedState() = exercise {
        val consent = review()
        server.version = "4.9"
        reject(ServerError.UNSUPPORTED, consent)
        server.version = "4.10.3.0"
        val another = review()
        server.played = false
        reject(ServerError.STALE, another)
        server.played = null
        reject(ServerError.UNSUPPORTED, review())
        server.played = true
        server.user = "different"
        reject(ServerError.ACCOUNT, review())
        assertTrue(server.posts.isEmpty())
    }

    @Test fun ignoredOrDestructiveResponsesDoNotAdvanceTheLocalSnapshot() = exercise {
        server.ignored = true
        reject(ServerError.STALE, review())
        server.ignored = false
        server.sideEffect = true
        reject(ServerError.STALE, review())
        assertEquals(0L, manager.bindings(profile).single().positionTicks)
        assertEquals(2, server.posts.size)
    }

    @Test fun episodePositionRequiresStableNumberAndKeepsUnwatchedStatus() = exercise {
        val api = EmbyApi(server.http)
        val session = app.momently.data.servers.ServerSession(profile, "example")
        val binding = manager.bindings(profile).single().copy(remoteId = "show", ref = MediaRef(MediaKind.SERIES, "tv"))
        val episode = RemoteEpisode("ep", 1, 1, "Pilot", false, 0L)
        server.played = false
        server.episode = 2
        val failure = assertFailsWith<ServerFailure> {
            api.updateEmbyEpisode(session, binding, episode, 600000000L) {}
        }
        assertEquals(ServerError.STALE, failure.reason)
        assertTrue(server.posts.isEmpty())
        server.episode = 1
        var checks = 0
        api.updateEmbyEpisode(session, binding, episode, 600000000L) { checks++ }
        assertEquals(2, checks)
        assertEquals(buildJsonObject { put("Played", false); put("PlaybackPositionTicks", 600000000L) }, server.posts.single())
    }
}

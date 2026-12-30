package app.momently.data

import app.momently.data.servers.*
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import kotlin.test.*

class ServerApiTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json; charset=utf-8")
    private val auth = """{"User":{"Id":"user1","Name":"Guest","ServerId":"s1"},
        "AccessToken":"sample-token","ServerId":"s1","SessionInfo":{"Id":"sid1","UserId":"user1","DeviceId":"device1"}}"""
    private val solo = """{"Id":"sid1","ServerId":"s1","DeviceId":"device1","UserId":"user1","IsActive":true,"AdditionalUsers":[]}"""
    private val movie = """{"Type":"Movie","Id":"42","ServerId":"s1","Name":"示例","ProductionYear":2024,
        "ProviderIds":{"Tmdb":"30","Imdb":"tt123","Unsupported":"15"},
        "UserData":{"ItemId":"42","IsFavorite":false,"Played":true,"PlaybackPositionTicks":12000000000}}"""
    private val views = """{"Items":[{"Id":"lib1","Name":"Movies","CollectionType":"movies"},
        {"Id":"lib2","Name":"TV","CollectionType":"tvshows"},{"Id":"lib3","Name":"Audio","CollectionType":"music"}]}"""

    private fun fixture(
        kind: ServerKind,
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
        block: suspend ServerApi.() -> Unit,
    ) = runBlocking {
        HttpClient(MockEngine) {
            followRedirects = false
            engine { addHandler(handler) }
        }.use { client ->
            val api = if (kind == ServerKind.EMBY) EmbyApi(client) else JellyfinApi(client)
            withTimeout(10_000) { api.block() }
        }
    }

    private suspend fun ServerApi.login() =
        authenticate("device1", " Home ", "https://MEDIA.test:8920/proxy/", "guest", "p&ss\"示例")

    @Test
    fun onlyAnAuthenticatedSingleItemLookupCanReportItemUnavailable() {
        for (kind in ServerKind.entries) {
            var status = HttpStatusCode.OK
            fixture(kind, { request ->
                if (status == HttpStatusCode.OK && request.url.encodedPath.endsWith("/AuthenticateByName")) respond(auth, headers = json)
                else respond("", status)
            }) {
                val session = login()
                val errors = listOf(
                    404 to ServerError.ITEM_UNAVAILABLE, 410 to ServerError.ITEM_UNAVAILABLE,
                    401 to ServerError.AUTH, 403 to ServerError.FORBIDDEN, 429 to ServerError.OFFLINE,
                    503 to ServerError.OFFLINE, 408 to ServerError.OFFLINE,
                )
                for ((code, reason) in errors) {
                    status = HttpStatusCode.fromValue(code)
                    val failure = assertFailsWith<ServerFailure> { item(session, "42") }
                    assertEquals(reason, failure.reason)
                    assertNull(failure.unavailable)
                }
                status = HttpStatusCode.NotFound
                assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> { views(session) }.reason)
                assertEquals(ServerError.UNSUPPORTED, assertFailsWith<ServerFailure> { poster(session, "42") }.reason)
                assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> { favorite(session, "42", true) }.reason)
                assertEquals(ServerError.ADDRESS, assertFailsWith<ServerFailure> { login() }.reason)
            }
        }
    }

    @Test
    fun distinguishesScopedEndpointsAndCredentialsAcrossBothFamilies() {
        for (kind in ServerKind.entries) {
            val emby = kind == ServerKind.EMBY
            val root = if (emby) "/proxy/emby" else "/proxy"
            val viewPath = if (emby) "/Users/user1/Views" else "/UserViews"
            val itemsPath = if (emby) "/Users/user1/Items" else "/Items"
            val favoritePath = if (emby) "/Users/user1/FavoriteItems/42" else "/UserFavoriteItems/42"
            val mutations = mutableListOf<HttpMethod>()
            fixture(kind, { request ->
                assertEquals("media.test", request.url.host)
                assertEquals(8920, request.url.port)
                assertTrue(request.url.encodedPath.startsWith("$root/"))
                val path = request.url.encodedPath.removePrefix(root)
                val authorization = request.headers[HttpHeaders.Authorization].orEmpty()
                assertTrue(authorization.startsWith(if (emby) "Emby " else "MediaBrowser "))
                assertTrue(authorization.contains("DeviceId=\"device1\""))
                assertFalse(request.url.toString().contains("sample-token"))
                val params = request.url.parameters
                if (path == "/Users/AuthenticateByName") {
                    assertEquals(HttpMethod.Post, request.method)
                    assertTrue(params.isEmpty())
                    assertNull(request.headers["X-Emby-Token"])
                    assertFalse(authorization.contains("Token="))
                    val payload = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    assertEquals("p&ss\"示例", payload["Pw"]?.jsonPrimitive?.content)
                    assertEquals("guest", payload["Username"]?.jsonPrimitive?.content)
                    return@fixture respond(auth, headers = json)
                }
                if (emby) {
                    assertEquals("sample-token", request.headers["X-Emby-Token"])
                    assertTrue(authorization.contains("UserId=\"user1\""))
                    assertNull(params["userId"])
                } else {
                    assertNull(request.headers["X-Emby-Token"])
                    assertTrue(authorization.contains("Token=\"sample-token\""))
                    if (path != "/Sessions/Logout") assertEquals("user1", params["userId"])
                }
                when (path) {
                    viewPath -> respond(views, headers = json)
                    itemsPath -> {
                        assertEquals(HttpMethod.Get, request.method)
                        assertEquals("Movie,Series", params[if (emby) "IncludeItemTypes" else "includeItemTypes"])
                        assertEquals("lib1", params[if (emby) "ParentId" else "parentId"])
                        assertEquals("40", params[if (emby) "StartIndex" else "startIndex"])
                        assertEquals("40", params[if (emby) "Limit" else "limit"])
                        respond("""{"Items":[$movie,{"Id":"43","Name":"Series","Type":"Series"}],"TotalRecordCount":50}""", headers = json)
                    }
                    "$itemsPath/42" -> respond(movie, headers = json)
                    favoritePath -> {
                        mutations += request.method
                        val favorite = request.method == HttpMethod.Post
                        respond("""{"ItemId":"42","IsFavorite":$favorite}""", headers = json)
                    }
                    "/Sessions/Logout" -> {
                        assertEquals(HttpMethod.Post, request.method)
                        respond("", if (emby) HttpStatusCode.OK else HttpStatusCode.NoContent)
                    }
                    else -> fail("Unexpected request")
                }
            }) {
                val session = login()
                assertEquals("https://media.test:8920$root", session.profile.baseUrl)
                assertEquals("Guest", session.profile.username)
                assertEquals("s1", session.profile.serverId)
                assertFalse(session.toString().contains(session.token))
                assertEquals(listOf("lib1", "lib2", "lib3"), views(session).map { it.id })
                val page = items(session, "lib1", 40)
                assertEquals(42, page.nextOffset)
                val result = item(session, "42")
                assertEquals(result, page.items.first())
                assertEquals(MediaKind.MOVIE, result.kind)
                assertEquals(2024, result.year)
                assertEquals(mapOf("imdb" to "tt123", "tmdb" to "30"), result.externalIds)
                assertEquals(12000000000L, result.positionTicks)
                assertEquals(true, result.played)
                assertEquals(false, result.favorite)
                assertEquals(MediaKind.SERIES, page.items.last().kind)
                assertNull(page.items.last().favorite)
                assertTrue(mutations.isEmpty())
                favorite(session, "42", true)
                favorite(session, "42", false)
                assertEquals(listOf(HttpMethod.Post, HttpMethod.Delete), mutations)
                logout(session)
            }
        }
    }

    @Test
    fun normalizesProxyPathsAndRejectsAmbiguousOrInsecureAddresses() {
        val kind = ServerKind.EMBY
        assertEquals("https://nas.lan/emby", serverBaseUrl(kind, "https://NAS.lan:443/emby/"))
        assertEquals("https://10.0.0.2:8920/a/b/emby", serverBaseUrl(kind, "https://10.0.0.2:8920/a/b/"))
        for (url in listOf(
            "http://test", "https://a.test?token=secret", "https://foo@bar", "https://127.1",
            "https://a.test/../api", "https://a.test/%2f", "https://example.com:0",
            "https://example.com:70000", "https://a.test/#secret", "https://a.test\\@b.test",
            "https://bad..test", "https://01.002.3.4", "https://a.test//api",
        )) {
            assertEquals(ServerError.ADDRESS, assertFailsWith<ServerFailure> { serverBaseUrl(kind, url) }.reason)
        }
    }

    @Test
    fun rejectsMismatchedIdentityAndUntrustedPathsBeforeSendingTokens() {
        var count = 0
        fixture(ServerKind.JELLYFIN, {
            val result = when (++count) {
                1 -> auth.replaceFirst("s1", "different")
                2 -> auth.replace("Guest", "Other")
                3 -> auth.replace("sample-token", "token\\nheader")
                else -> auth
            }
            respond(result, headers = json)
        }) {
            repeat(2) { assertEquals(ServerError.ACCOUNT, assertFailsWith<ServerFailure> { login() }.reason) }
            assertEquals(ServerError.RESPONSE, assertFailsWith<ServerFailure> { login() }.reason)
            val session = login()
            assertFailsWith<ServerFailure> { item(session, "../bad") }
            assertFailsWith<ServerFailure> { favorite(session, "42?userId=other", true) }
            assertFailsWith<ServerFailure> { items(session, "lib/escape", 0) }
            assertFailsWith<ServerFailure> { items(session, "lib", -1) }
            val wrong = ServerSession(session.profile.copy(kind = ServerKind.EMBY), session.token)
            assertEquals(ServerError.ACCOUNT, assertFailsWith<ServerFailure> { views(wrong) }.reason)
            assertEquals(4, count)
        }
    }

    @Test
    fun rejectsRedirectsAndOversizeResponsesAndSanitizesFailures() {
        var count = 0
        fixture(ServerKind.EMBY, {
            when (++count) {
                1 -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://other.test"))
                2 -> respond("secret", HttpStatusCode.Unauthorized)
                3 -> respond("secret", HttpStatusCode.Forbidden)
                4 -> respond("secret", HttpStatusCode.ServiceUnavailable)
                5 -> respond(ByteArray(2 * 1024 * 1024 + 1), headers = json)
                6 -> respond("""{"secret":""", headers = json)
                else -> error("secret")
            }
        }) {
            for (reason in listOf(
                ServerError.ADDRESS, ServerError.AUTH, ServerError.FORBIDDEN, ServerError.OFFLINE,
                ServerError.RESPONSE, ServerError.RESPONSE, ServerError.OFFLINE,
            )) {
                val failure = assertFailsWith<ServerFailure> { login() }
                assertEquals(reason, failure.reason)
                assertEquals(reason.name, failure.message)
                assertNull(failure.cause)
            }
            assertEquals(7, count)
        }
    }

    @Test
    fun episodePagingCountsSkippedRowsAndPreservesSpecialsAndUnknownProgress() {
        for (kind in ServerKind.entries) {
            val emby = kind == ServerKind.EMBY
            val root = if (emby) "/proxy/emby" else "/proxy"
            fixture(kind, { request ->
                if (request.url.encodedPath.endsWith("/AuthenticateByName")) return@fixture respond(auth, headers = json)
                assertEquals(HttpMethod.Get, request.method)
                assertEquals("$root/Shows/series1/Episodes", request.url.encodedPath)
                val params = request.url.parameters
                assertEquals("user1", params[if (emby) "UserId" else "userId"])
                assertEquals("true", params[if (emby) "EnableUserData" else "enableUserData"])
                assertEquals("false", params[if (emby) "EnableImages" else "enableImages"])
                assertEquals("false", params[if (emby) "IsMissing" else "isMissing"])
                assertEquals("40", params[if (emby) "Limit" else "limit"])
                val rows = when (params[if (emby) "StartIndex" else "startIndex"]) {
                    "0" -> """[
                        {"Type":"Episode","SeriesId":"series1","Id":"a","Name":"Special","ParentIndexNumber":0,"IndexNumber":1},
                        {"Type":"Episode","SeriesId":"series1","Id":"b","Name":"Pack","ParentIndexNumber":1,"IndexNumber":1,"IndexNumberEnd":2},
                        {"Type":"Episode","SeriesId":"series1","Id":"c","Name":"Unknown","IndexNumber":1}
                    ]"""
                    "3" -> """[{"Type":"Episode","SeriesId":"series1","Id":"d","Name":"Extra","ParentIndexNumber":1,"IndexNumber":0}]"""
                    "4" -> """[{"Type":"Episode","SeriesId":"series1","Id":"e","Name":"第三集","ParentIndexNumber":1,
                        "IndexNumber":3,"IndexNumberEnd":null,"UserData":{"ItemId":"e","Played":false,"PlaybackPositionTicks":12000000000}}]"""
                    else -> fail("Unexpected offset")
                }
                respond("""{"Items":$rows,"TotalRecordCount":5}""", headers = json)
            }) {
                val session = login()
                val first = episodes(session, "series1", 0)
                assertEquals(EpisodePage(listOf(RemoteEpisode("a", 0, 1, "Special", null, null)), 3, 5, 2), first)
                val skipped = episodes(session, "series1", checkNotNull(first.nextOffset))
                assertEquals(EpisodePage(emptyList(), 4, 5, 1), skipped)
                val last = episodes(session, "series1", checkNotNull(skipped.nextOffset))
                val episode = RemoteEpisode("e", 1, 3, "第三集", false, 12_000_000_000L)
                assertEquals(EpisodePage(listOf(episode), null, 5, 0), last)
            }
        }
    }

    @Test
    fun episodesRejectDifferentParentsServersAndMismatchedUserData() {
        val valid = """{"Type":"Episode","SeriesId":"show","Id":"ep","ServerId":"s1","Name":"Pilot",
            "ParentIndexNumber":1,"IndexNumber":1,"UserData":{"ItemId":"ep","Played":true}}"""
        val responses = listOf(
            valid.replace("show", "another") to ServerError.STALE,
            valid.replace("s1", "s2") to ServerError.ACCOUNT,
            valid.replace("Episode", "Movie") to ServerError.UNSUPPORTED,
            valid.replace("\"ItemId\":\"ep\"", "\"ItemId\":\"other\"") to ServerError.RESPONSE,
            "$valid,$valid" to ServerError.RESPONSE,
            List(41) { valid }.joinToString() to ServerError.RESPONSE,
        )
        var calls = 0
        fixture(ServerKind.JELLYFIN, { request ->
            if (request.url.encodedPath.endsWith("/AuthenticateByName")) return@fixture respond(auth, headers = json)
            val rows = responses[calls++].first
            respond("""{"Items":[$rows]}""", headers = json)
        }) {
            val session = login()
            assertFailsWith<ServerFailure> { episodes(session, "../show", 0) }
            assertFailsWith<ServerFailure> { episodes(session, "show", -1) }
            assertEquals(0, calls)
            for ((_, reason) in responses) {
                assertEquals(reason, assertFailsWith<ServerFailure> { episodes(session, "show", 0) }.reason)
            }
        }
    }

    @Test
    fun jellyfinMarksOneItemForTheAuthenticatedUserWithoutSupplyingAPlayDate() {
        var writes = 0
        var checks = 0
        fixture(ServerKind.JELLYFIN, { request ->
            if (request.url.encodedPath.endsWith("/AuthenticateByName")) return@fixture respond(auth, headers = json)
            if (request.url.encodedPath == "/proxy/Sessions") {
                assertEquals(HttpMethod.Get, request.method)
                assertEquals(setOf("deviceId"), request.url.parameters.names())
                assertEquals("device1", request.url.parameters["deviceId"])
                assertEquals(writes, checks++)
                return@fixture respond("[$solo]", headers = json)
            }
            assertEquals(writes + 1, checks)
            assertEquals("/proxy/UserPlayedItems/42", request.url.encodedPath)
            assertEquals(HttpMethod.Post, request.method)
            assertEquals(setOf("userId"), request.url.parameters.names())
            assertEquals("user1", request.url.parameters["userId"])
            assertTrue(request.headers[HttpHeaders.Authorization].orEmpty().contains("Token=\"sample-token\""))
            val result = when (++writes) {
                1 -> """{"ItemId":"42","Played":true,"PlaybackPositionTicks":0}"""
                2 -> """{"ItemId":"43","Played":true}"""
                3 -> """{"ItemId":"42","Played":false}"""
                else -> """{"Played":true}"""
            }
            respond(result, headers = json)
        }) {
            val session = login()
            assertEquals("sid1", session.sessionId)
            assertFailsWith<ServerFailure> { markPlayed(session, "../42") }
            assertEquals(0, writes)
            assertEquals(0, checks)
            markPlayed(session, "42")
            repeat(3) {
                assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> { markPlayed(session, "42") }.reason)
            }
            assertEquals(4, writes)
            assertEquals(4, checks)
        }
    }

    @Test
    fun jellyfinNeverPostsIfCurrentSessionCannotBeVerifiedAsPrivate() {
        val rows = listOf(
            "[]", "{}", "[$solo,$solo]",
            "[$solo]".replace("sid1", "stale"),
            "[$solo]".replace("user1", "other"),
            "[$solo]".replace("device1", "other"),
            "[$solo]".replace("s1", "other"),
            "[$solo]".replace("true", "false"),
            "[$solo]".replace("AdditionalUsers", "Unknown"),
            "[$solo]".replace("[]", "null"),
            "[$solo]".replace("[]", """[{"UserId":"other"}]"""),
        )
        var checks = 0
        fixture(ServerKind.JELLYFIN, { request ->
            if (request.url.encodedPath.endsWith("/AuthenticateByName")) return@fixture respond(auth, headers = json)
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/proxy/Sessions", request.url.encodedPath)
            val result = rows.getOrNull(checks++)
            if (result == null) respond("", HttpStatusCode.Forbidden) else respond(result, headers = json)
        }) {
            val session = login()
            val unavailable = ServerSession(session.profile, session.token)
            assertEquals(ServerError.UNSUPPORTED, assertFailsWith<ServerFailure> { markPlayed(unavailable, "42") }.reason)
            assertEquals(0, checks)
            repeat(rows.size) {
                assertEquals(ServerError.UNSUPPORTED, assertFailsWith<ServerFailure> { markPlayed(session, "42") }.reason)
            }
            assertEquals(ServerError.FORBIDDEN, assertFailsWith<ServerFailure> { markPlayed(session, "42") }.reason)
            assertEquals(rows.size + 1, checks)
        }
    }

    @Test
    fun embyPlayedResponseMayOmitButNeverContradictTheTargetId() {
        val replies = listOf(
            """{"PlaybackPositionTicks":0,"PlayCount":1,"IsFavorite":false,"Played":true}""",
            """{"ItemId":"43","Played":true}""", """{"ItemId":null,"Played":true}""",
            """{"Played":false}""", """{"Played":"true"}""", """{}""",
        ).iterator()
        fixture(ServerKind.EMBY, { request ->
            when (request.url.encodedPath) {
                "/proxy/emby/Users/AuthenticateByName" -> respond(auth, headers = json)
                "/proxy/emby/Sessions" -> respond("[$solo]", headers = json)
                "/proxy/emby/Users/user1/PlayedItems/42" -> respond(replies.next(), headers = json)
                else -> fail("Unexpected endpoint")
            }
        }) {
            val session = login()
            markPlayed(session, "42")
            while (replies.hasNext()) {
                assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> { markPlayed(session, "42") }.reason)
            }
        }
    }

    @Test
    fun checksEmbyPlayedScopeAndDeclinesSharedJellyfinSessions() {
        fixture(ServerKind.EMBY, { request ->
            when (request.url.encodedPath) {
                "/proxy/emby/Users/AuthenticateByName" -> respond(auth, headers = json)
                "/proxy/emby/Sessions" -> {
                    assertEquals("device1", request.url.parameters["DeviceId"])
                    respond("[$solo]", headers = json)
                }
                "/proxy/emby/Users/user1/PlayedItems/42" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    respond("""{"ItemId":"42","Played":true}""", headers = json)
                }
                else -> fail("Unexpected endpoint")
            }
        }) {
            val session = login()
            markPlayed(session, "42")
            for (field in PlaybackField.entries) {
                assertEquals(ServerError.UNSUPPORTED, assertFailsWith<ServerFailure> {
                    updateField(session, "42", field, 1)
                }.reason)
            }
        }
        fixture(ServerKind.JELLYFIN, {
            val group = auth.replace(""""SessionInfo":{""", """"SessionInfo":{"AdditionalUsers":[{"UserId":"other"}],""")
            respond(group, headers = json)
        }) {
            assertEquals(ServerError.ACCOUNT, assertFailsWith<ServerFailure> { login() }.reason)
        }
    }

    @Test
    fun optionalPlaybackFieldsMustBeTypedBeforeOfferingOrAcknowledgingChanges() {
        for (kind in ServerKind.entries) {
            var user = "{}"
            var response = "{}"
            var server = ""
            fixture(kind, { request ->
                val path = request.url.encodedPath
                val data = when {
                    path.endsWith("/AuthenticateByName") -> auth
                    request.method != HttpMethod.Get -> response
                    path.endsWith("/Episodes") -> """{"Items":[{"Type":"Episode","SeriesId":"show","Id":"42",
                        "Name":"Pilot","ParentIndexNumber":1,"IndexNumber":1,"UserData":$user}]}"""
                    else -> """{"Type":"Movie","Id":"42","Name":"Film",$server"UserData":$user}"""
                }
                respond(data, headers = json)
            }) {
                val session = login()
                for (fields in listOf(
                    "{}", """{"Played":null,"IsFavorite":null,"PlaybackPositionTicks":null}""",
                    """{"Played":"false","IsFavorite":"true","PlaybackPositionTicks":"0"}""",
                    """{"Played":"true","IsFavorite":"false","PlaybackPositionTicks":"200"}""",
                )) {
                    user = fields
                    val row = item(session, "42")
                    assertNull(row.favorite)
                    assertNull(row.played)
                    assertNull(row.positionTicks)
                    val episode = episodes(session, "show", 0).items.single()
                    assertNull(episode.played)
                    assertNull(episode.positionTicks)
                    assertNull(watchedDirection(true, episode.played, episode.positionTicks))
                }
                user = """{"Played":false,"PlaybackPositionTicks":0}"""
                val valid = item(session, "42")
                assertEquals(SyncDirection.PUSH, watchedDirection(true, valid.played, valid.positionTicks))
                server = """"ServerId":123,"""
                assertEquals(ServerError.ACCOUNT, assertFailsWith<ServerFailure> { item(session, "42") }.reason)
                server = ""
                user = """{"ItemId":42,"Played":false,"PlaybackPositionTicks":0}"""
                assertEquals(ServerError.RESPONSE, assertFailsWith<ServerFailure> { item(session, "42") }.reason)
                assertEquals(ServerError.RESPONSE, assertFailsWith<ServerFailure> { episodes(session, "show", 0) }.reason)
                for (wrong in listOf("""{"ItemId":42,"IsFavorite":true}""", """{"IsFavorite":"true"}""")) {
                    response = wrong
                    assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> { favorite(session, "42", true) }.reason)
                }
                response = """{"IsFavorite":true}"""
                favorite(session, "42", true)
            }
        }
    }

    @Test
    fun protectsItemIdentityAndDoesNotAcceptWrongFavoriteResult() {
        var count = 0
        fixture(ServerKind.EMBY, {
            val data = when (++count) {
                1 -> auth
                2 -> movie.replace("s1", "s2")
                3 -> movie.replace("Movie", "Episode")
                4 -> movie
                5 -> """{"ItemId":"42","IsFavorite":false}"""
                else -> """{"Items":[],"TotalRecordCount":0}"""
            }
            respond(data, headers = json)
        }) {
            val session = login()
            assertEquals(ServerError.ACCOUNT, assertFailsWith<ServerFailure> { item(session, "42") }.reason)
            assertEquals(ServerError.UNSUPPORTED, assertFailsWith<ServerFailure> { item(session, "42") }.reason)
            assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> { item(session, "43") }.reason)
            assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> { favorite(session, "42", true) }.reason)
            assertEquals(ServerPage(emptyList(), null, 0), items(session, "lib", 0))
        }
    }

    private val account = """{"Id":"user1","Name":"guest","ServerId":"s1"}"""

    @Test
    fun restoringStoredTokensRevalidatesUserServerAndNameOnBothServices() {
        for (kind in ServerKind.entries) {
            val emby = kind == ServerKind.EMBY
            val path = if (emby) "/proxy/emby/Users/user1" else "/proxy/Users/Me"
            var response = account
            var reads = 0
            fixture(kind, { request ->
                if (request.url.encodedPath.endsWith("/AuthenticateByName")) return@fixture respond(auth, headers = json)
                reads++
                assertEquals(HttpMethod.Get, request.method)
                assertEquals(path, request.url.encodedPath)
                assertTrue(request.url.parameters.isEmpty())
                val authorization = request.headers[HttpHeaders.Authorization].orEmpty()
                assertTrue(authorization.contains("DeviceId=\"device1\""))
                if (emby) {
                    assertEquals("stored", request.headers["X-Emby-Token"])
                    assertTrue(authorization.contains("UserId=\"user1\""))
                } else {
                    assertTrue(authorization.contains("Token=\"stored\""))
                    assertNull(request.headers["X-Emby-Token"])
                }
                respond(response, headers = json)
            }) {
                val profile = login().profile
                assertEquals(ServerError.AUTH, assertFailsWith<ServerFailure> { restore(profile, "invalid\ntoken") }.reason)
                assertEquals(0, reads)
                val restored = restore(profile, "stored")
                assertTrue(restored.restored)
                assertEquals(profile, restored.profile)
                assertNull(restored.sessionId)
                for (wrong in listOf(
                    account.replace("user1", "user2"),
                    account.replace("s1", "another"),
                    account.replace("guest", "admin"),
                )) {
                    response = wrong
                    assertEquals(ServerError.ACCOUNT, assertFailsWith<ServerFailure> { restore(profile, "stored") }.reason)
                }
                response = """{"Id":"user1","Name":"Guest"}"""
                assertEquals(ServerError.RESPONSE, assertFailsWith<ServerFailure> { restore(profile, "stored") }.reason)
                assertEquals(5, reads)
            }
        }
    }

    @Test
    fun onlyExactJellyfinPersonalHalfPointsAreEligibleForReview() {
        for (kind in ServerKind.entries) {
            var score = "null"
            fixture(kind, { request ->
                if (request.url.encodedPath.endsWith("/AuthenticateByName")) return@fixture respond(auth, headers = json)
                val data = movie.replace("\"UserData\":{", "\"CommunityRating\":7.5,\"UserData\":{\"Rating\":$score,")
                respond(data, headers = json)
            }) {
                val session = login()
                for ((input, expected) in listOf(
                    "0" to 0, "8.5" to 17, "10" to 20, "null" to null,
                    "8.25" to null, "-0.5" to null, "10.5" to null, "false" to null, "\"8.5\"" to null,
                )) {
                    score = input
                    val row = item(session, "42")
                    assertEquals(if (kind == ServerKind.JELLYFIN) expected else null, row.rating)
                    assertEquals(kind == ServerKind.JELLYFIN && input != "null" && expected == null, row.ratingUnsupported)
                }
            }
        }
    }

    @Test
    fun jellyfinPostsOnlyTheRequestedUserFieldAndChecksItsExactEcho() {
        val ticks = 12_000_000_001L
        var expected = buildJsonObject { put("PlaybackPositionTicks", ticks) }
        var response = """{"ItemId":"42","PlaybackPositionTicks":$ticks}"""
        var posts = 0
        fixture(ServerKind.JELLYFIN, { request ->
            if (request.url.encodedPath.endsWith("/AuthenticateByName")) return@fixture respond(auth, headers = json)
            posts++
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/proxy/UserItems/42/UserData", request.url.encodedPath)
            assertEquals(setOf("userId"), request.url.parameters.names())
            assertEquals("user1", request.url.parameters["userId"])
            assertEquals(expected, Json.parseToJsonElement((request.body as TextContent).text).jsonObject)
            respond(response, headers = json)
        }) {
            val session = login()
            for ((field, invalid) in listOf(
                PlaybackField.POSITION to -1L, PlaybackField.RATING to -1L, PlaybackField.RATING to 21L,
            )) {
                assertEquals(ServerError.RESPONSE, assertFailsWith<ServerFailure> {
                    updateField(session, "42", field, invalid)
                }.reason)
            }
            assertFailsWith<ServerFailure> { updateField(session, "../42", PlaybackField.POSITION, ticks) }
            assertEquals(ServerError.UNSUPPORTED, assertFailsWith<ServerFailure> {
                updateField(session, "42", PlaybackField.PLAYED, 1)
            }.reason)
            assertEquals(0, posts)
            updateField(session, "42", PlaybackField.POSITION, ticks)
            response = """{"ItemId":"42","PlaybackPositionTicks":12000000000}"""
            assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> {
                updateField(session, "42", PlaybackField.POSITION, ticks)
            }.reason)
            response = """{"ItemId":"42","PlaybackPositionTicks":"$ticks"}"""
            assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> {
                updateField(session, "42", PlaybackField.POSITION, ticks)
            }.reason)
            expected = buildJsonObject { put("Rating", 8.5) }
            response = """{"ItemId":"42","Rating":8.5,"IsFavorite":true}"""
            updateField(session, "42", PlaybackField.RATING, 17)
            for (wrong in listOf(
                """{"ItemId":"other","Rating":8.5}""", """{"Rating":8.5}""",
                """{"ItemId":"42","Rating":8.25}""", """{"ItemId":"42","Rating":9}""",
                """{"ItemId":"42","CommunityRating":8.5}""",
            )) {
                response = wrong
                assertEquals(ServerError.STALE, assertFailsWith<ServerFailure> {
                    updateField(session, "42", PlaybackField.RATING, 17)
                }.reason)
            }
            assertEquals(9, posts)
        }
    }

    @Test
    fun restoredEmbyNeedsExactlyOneMatchingPrivateSessionBeforeEachPlayedWrite() {
        val invalid = listOf(
            "[]", "[$solo,$solo]", "[$solo]".replace("sid1", "../invalid"),
            "[$solo]".replace("user1", "another"), "[$solo]".replace("s1", "another"),
            "[$solo]".replace("device1", "another"), "[$solo]".replace("AdditionalUsers", "Unknown"),
            "[$solo]".replace("[]", """[{"UserId":"other"}]"""),
        )
        var sessions = "[]"
        var checks = 0
        var writes = 0
        fixture(ServerKind.EMBY, { request ->
            when (request.url.encodedPath) {
                "/proxy/emby/Users/AuthenticateByName" -> respond(auth, headers = json)
                "/proxy/emby/Users/user1" -> respond(account, headers = json)
                "/proxy/emby/Sessions" -> {
                    checks++
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals(setOf("DeviceId"), request.url.parameters.names())
                    assertEquals("device1", request.url.parameters["DeviceId"])
                    respond(sessions, headers = json)
                }
                "/proxy/emby/Users/user1/PlayedItems/42" -> {
                    writes++
                    assertEquals(HttpMethod.Post, request.method)
                    assertTrue(request.url.parameters.isEmpty())
                    assertEquals("stored", request.headers["X-Emby-Token"])
                    respond("""{"ItemId":"42","Played":true}""", headers = json)
                }
                else -> fail("Unexpected endpoint")
            }
        }) {
            val session = restore(login().profile, "stored")
            assertNull(session.sessionId)
            for (rows in invalid) {
                sessions = rows
                assertEquals(ServerError.UNSUPPORTED, assertFailsWith<ServerFailure> { markPlayed(session, "42") }.reason)
            }
            assertEquals(0, writes)
            sessions = "[$solo]"
            markPlayed(session, "42")
            sessions = "[]"
            assertEquals(ServerError.UNSUPPORTED, assertFailsWith<ServerFailure> { markPlayed(session, "42") }.reason)
            assertEquals(1, writes)
            assertEquals(invalid.size + 2, checks)
        }
    }

    @Test
    fun primaryImageUsesTheAuthenticatedSubpathWithoutCredentialsInUrls() {
        for (kind in ServerKind.entries) {
            val emby = kind == ServerKind.EMBY
            val root = if (emby) "/proxy/emby" else "/proxy"
            val bytes = byteArrayOf(10, 20, 30)
            fixture(kind, { request ->
                if (request.url.encodedPath.endsWith("AuthenticateByName")) return@fixture respond(auth, headers = json)
                assertEquals("$root/Items/42/Images/Primary", request.url.encodedPath)
                assertEquals(HttpMethod.Get, request.method)
                assertEquals("media.test", request.url.host)
                assertEquals(URLProtocol.HTTPS, request.url.protocol)
                assertEquals("800", request.url.parameters[if (emby) "MaxWidth" else "maxWidth"])
                assertEquals("1200", request.url.parameters[if (emby) "MaxHeight" else "maxHeight"])
                assertEquals("Jpg", request.url.parameters[if (emby) "Format" else "format"])
                assertEquals(3, request.url.parameters.names().size)
                assertFalse(request.url.toString().contains("sample-token"))
                assertEquals("no-store", request.headers[HttpHeaders.CacheControl])
                if (emby) assertEquals("sample-token", request.headers["X-Emby-Token"])
                else assertTrue(request.headers[HttpHeaders.Authorization].orEmpty().contains("sample-token"))
                respond(bytes, headers = headersOf(HttpHeaders.ContentType, "image/jpeg"))
            }) {
                val session = login()
                assertContentEquals(bytes, poster(session, "42").bytes)
                assertFailsWith<ServerFailure> { poster(session, "../private") }
            }
        }
    }

    @Test
    fun invalidOrRedirectedImagesAndExpiredCredentialsFailClosed() {
        var calls = 0
        fixture(ServerKind.JELLYFIN, { request ->
            if (request.url.encodedPath.endsWith("AuthenticateByName")) return@fixture respond(auth, headers = json)
            calls++
            when (calls) {
                1 -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.org/"))
                2 -> respond("not an image", headers = json)
                3 -> respond(ByteArray(MAX_ARTWORK_BYTES + 1), headers = headersOf(HttpHeaders.ContentType, "image/png"))
                4 -> respond("", HttpStatusCode.NotFound)
                5 -> respond("", HttpStatusCode.Unauthorized)
                6 -> respond(byteArrayOf(1), headers = headers {
                    append(HttpHeaders.ContentType, "image/png")
                    append(HttpHeaders.CacheControl, "private, no-store")
                })
                else -> error("Unexpected image request")
            }
        }) {
            val session = login()
            for (reason in listOf(ServerError.ADDRESS, ServerError.RESPONSE, ServerError.RESPONSE,
                ServerError.UNSUPPORTED, ServerError.AUTH, ServerError.RESPONSE)) {
                assertEquals(reason, assertFailsWith<ServerFailure> { poster(session, "42") }.reason)
            }
            assertEquals(6, calls)
        }
    }
}

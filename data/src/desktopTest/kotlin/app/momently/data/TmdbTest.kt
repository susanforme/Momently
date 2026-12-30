package app.momently.data

import app.momently.data.providers.*
import app.momently.data.servers.*
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class TmdbTest {
    private val token = "a".repeat(80)
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun fetchesLocalizedSearchThenDetailsWithCreditsForBothKinds() = runTest {
        val client = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            assertEquals("api.themoviedb.org", request.url.host)
            assertEquals("Bearer $token", request.headers[HttpHeaders.Authorization])
            assertFalse(token in request.url.toString())
            assertEquals("zh-CN", request.url.parameters["language"])
            assertTrue(path in listOf("/3/search/movie", "/3/search/tv", "/3/movie/42", "/3/tv/42"))
            val body = if (path.contains("search")) {
                assertEquals("false", request.url.parameters["include_adult"])
                """{"results":[{"id":42,"name":"剧集","title":"电影","original_title":"Cinema","release_date":"2014-04-03",
                    "first_air_date":"2020-03-02","overview":"A","poster_path":"/ok.jpg","vote_average":8.67,"vote_count":19},
                    {"adult":true,"id":2,"name":"X","title":"X"}]}"""
            } else {
                assertEquals("credits,alternative_titles,external_ids", request.url.parameters["append_to_response"])
                """{"id":42,"genres":[{"name":"Drama"}],"created_by":[{"name":"Writer"}],"runtime":112,"episode_run_time":[43],
                    "number_of_seasons":3,"number_of_episodes":12,"credits":{"cast":[{"name":"Actor"}],
                    "crew":[{"job":"Director","name":"Director"},{"job":"Production","name":"Other"}]}}"""
            }
            respond(body, headers = json)
        })
        client.use {
            val provider = TmdbProvider(ProviderTransport(client)) { token }
            for (kind in listOf(MediaKind.MOVIE, MediaKind.SERIES)) {
                val tv = kind == MediaKind.SERIES
                val result = provider.search(kind, "Title", "zh").single()
                assertEquals(if (tv) "剧集" else "电影", result.title)
                assertEquals("https://image.tmdb.org/t/p/w342/ok.jpg", checkedCoverUrl(ArtworkSource.TMDB, result.imageUrl!!))
                val full = provider.details(kind, result)
                val info = assertNotNull(full.screen)
                assertTrue(info.complete)
                assertEquals(87, info.scoreTenths)
                assertEquals(if (tv) "Writer" else "Director", info.creators)
                assertEquals("Actor", info.cast)
                assertEquals("Drama", info.genres)
                assertEquals(if (tv) 43 else 112, info.minutes)
                assertEquals(if (tv) "2020-03-02" else "2014-04-03", info.date)
                assertEquals(info, ScreenInfo.decode(info.encode()))
            }
        }
    }

    @Test
    fun missingLocalizedPosterFallsBackByIdWithoutChangingMetadata() = runTest {
        HttpClient(MockEngine { request ->
            assertEquals("api.themoviedb.org", request.url.host)
            val id = request.url.encodedPath.substringAfterLast('/')
            val body = when (request.url.parameters["language"]) {
                "zh-CN" -> """{"id":$id,"title":"电影","name":"电视剧","overview":"中文版","poster_path":null}"""
                "en-US" -> {
                    assertNull(request.url.parameters["append_to_response"])
                    when (id) {
                        "42" -> """{"id":42,"title":"Film","name":"TV","poster_path":"/poster.png"}"""
                        "43" -> """{"id":44,"poster_path":"/wrong.jpg"}"""
                        "44" -> """{"id":44,"poster_path":"/../bad.jpg"}"""
                        else -> return@MockEngine respond("Unavailable", HttpStatusCode.ServiceUnavailable)
                    }
                }
                else -> error("Unexpected locale")
            }
            respond(body, headers = json)
        }).use { client ->
            val provider = TmdbProvider(ProviderTransport(client)) { token }
            for (kind in listOf(MediaKind.MOVIE, MediaKind.SERIES)) {
                val route = if (kind == MediaKind.MOVIE) "movie" else "tv"
                suspend fun lookup(id: String) = provider.details(kind, MetadataCandidate(
                    ProviderId.TMDB, id, "Title", "", "zh-CN", "https://www.themoviedb.org/$route/$id",
                ))
                val details = lookup("42")
                assertEquals(details.imageUrl, provider.poster(kind, "42", "zh-CN"))
                assertNull(provider.poster(kind, "43", "zh-CN"))
                assertEquals("https://image.tmdb.org/t/p/w342/poster.png",
                    checkedCoverUrl(ArtworkSource.TMDB, assertNotNull(details.imageUrl)))
                assertEquals("中文版", details.description)
                assertEquals("zh-CN", details.language)
                assertEquals(if (kind == MediaKind.MOVIE) "电影" else "电视剧", details.title)
                for (id in listOf("43", "44", "45")) {
                    val unavailable = lookup(id)
                    assertNull(unavailable.imageUrl)
                    assertEquals("中文版", unavailable.description)
                }
            }
        }
    }

    @Test
    fun replacementMustAuthenticateBeforeChangingTheSavedSecret() = runTest {
        val store = object : VaultStore {
            var saved: String? = null
            override fun read(key: String) = saved
            override fun write(key: String, value: String) { saved = value }
            override fun delete(key: String) { saved = null }
        }
        fun open() = OnlineMetadata(BoundVault { store }) {
            HttpClient(MockEngine { request ->
                if (request.headers[HttpHeaders.Authorization] == "Bearer $token")
                    respond("""{"results":[]}""", headers = json)
                else respond("Denied", HttpStatusCode.Unauthorized)
            })
        }
        val first = open()
        try {
            first.connectTmdb(token)
            assertFailsWith<ProviderAccessException> { first.connectTmdb("b".repeat(80)) }
        } finally { first.close() }
        val next = open()
        try {
            assertTrue(next.hasTmdbToken())
            assertTrue(next.search(ProviderId.TMDB, MediaKind.MOVIE, "film", "en").isEmpty())
            next.disconnectTmdb()
            assertFalse(next.hasTmdbToken())
            assertFailsWith<ProviderAccessException> { next.search(ProviderId.TMDB, MediaKind.MOVIE, "film", "en") }
        } finally { next.close() }
    }

    @Test
    fun rejectsWrongIdentityUnsafePathsAndUnratedScores() = runTest {
        HttpClient(MockEngine {
            respond("""{"id":12,"results":[{"id":11,"title":"Film","vote_average":9.8,"vote_count":0,
                "release_date":"0000-00-00","poster_path":"/../secret.jpg"}]}""", headers = json)
        }).use {
            val provider = TmdbProvider(ProviderTransport(it)) { token }
            val result = provider.search(MediaKind.MOVIE, "Test", "en").single()
            assertNull(result.imageUrl)
            assertNull(result.screen?.scoreTenths)
            assertEquals("", result.screen?.date)
            assertFailsWith<IllegalArgumentException> { provider.details(MediaKind.MOVIE, result) }
            assertFailsWith<IllegalArgumentException> { provider.details(MediaKind.MOVIE, result.copy(externalId = "1/2")) }
            assertFailsWith<IllegalArgumentException> {
                checkedCoverUrl(ArtworkSource.TMDB, "https://example.org/t/p/w342/ok.jpg")
            }
        }
    }
}

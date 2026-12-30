package app.momently.data

import app.momently.data.providers.ProviderTransport
import app.momently.data.providers.TmdbProvider
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class TmdbCatalogTest {
    private val token = "t".repeat(64)
    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val item = MetadataCandidate(ProviderId.TMDB, "12", "Lake", "", "zh-CN", "https://www.themoviedb.org/tv/12")
    private val configuration = """{"images":{"secure_base_url":"https://image.tmdb.org/t/p/",
        "logo_sizes":["w45","w154","original"],"poster_sizes":["w185","w342","w500"],
        "backdrop_sizes":["w300","w780","w1280"],"still_sizes":["w92","w185","w300"]}}"""

    @Test
    fun keepsSpecialsAndRejectsMisnumberedEpisodesWithoutSynthesizingHistory() = runTest {
        val client = HttpClient(MockEngine { request ->
            assertEquals("Bearer $token", request.headers[HttpHeaders.Authorization])
            assertEquals("api.themoviedb.org", request.url.host)
            val data = when (request.url.encodedPath) {
                "/3/tv/12" -> """{"id":12,"name":"湖","seasons":[{"id":4,"season_number":0,"name":"特别篇","episode_count":2}],
                    "alternative_titles":{"results":[{"title":"湖水"},{"title":"湖水"}]},
                    "external_ids":{"imdb_id":"tt45678","tvdb_id":59}}"""
                "/3/tv/12/season/0" -> {
                    assertEquals("zh-CN", request.url.parameters["language"])
                    """{"id":4,"season_number":0,"episodes":[
                        {"id":51,"show_id":12,"season_number":0,"episode_number":1,"name":"春","air_date":"2020-02-29",
                         "runtime":25,"still_path":"/still.jpg","crew":[{"job":"Director","name":"D"}]},
                        {"id":52,"show_id":13,"season_number":0,"episode_number":2},
                        {"id":53,"show_id":12,"season_number":1,"episode_number":3},
                        {"id":54,"show_id":12,"season_number":0,"episode_number":4},
                        {"id":55,"show_id":12,"season_number":0,"episode_number":4}]}"""
                }
                "/3/configuration" -> configuration
                else -> error("Unexpected request")
            }
            respond(data, headers = json)
        })
        client.use {
            val provider = TmdbProvider(ProviderTransport(client)) { token }
            val candidate = provider.details(MediaKind.SERIES, item)
            val info = assertNotNull(candidate.screen)
            assertEquals(listOf("湖水"), info.aliases)
            assertEquals("tt45678", info.imdb)
            assertEquals("59", info.tvdb)
            assertEquals(info, ScreenInfo.decode(info.encode()))
            val season = info.seasonIndex.single()
            assertEquals(0, season.number)
            val result = provider.season(candidate, season)
            assertEquals(4, result.skipped)
            assertEquals("51", result.catalog().episodes.single().externalId)
            val special = result.episodes.single()
            assertEquals("2020-02-29", special.airedOn.toString())
            assertEquals("D", special.directors)
            assertEquals("https://image.tmdb.org/t/p/w300/still.jpg", special.still?.url)
            assertFailsWith<IllegalArgumentException> { provider.season(candidate, season.copy(number = 1)) }
        }
    }

    @Test
    fun choosesConfiguredSizesRanksLocalesAndNeverSendsBearerToImageHost() = runTest {
        val movie = item.copy(sourceUrl = "https://www.themoviedb.org/movie/12")
        HttpClient(MockEngine { request ->
            assertFalse(token in request.url.toString())
            if (request.url.host == "image.tmdb.org") {
                assertNull(request.headers[HttpHeaders.Authorization])
                val bytes = java.io.ByteArrayOutputStream().also {
                    javax.imageio.ImageIO.write(java.awt.image.BufferedImage(24, 48, 1), "png", it)
                }.toByteArray()
                respond(bytes, headers = headersOf(HttpHeaders.ContentType, "image/png"))
            } else {
                assertEquals("Bearer $token", request.headers[HttpHeaders.Authorization])
                val data = when (request.url.encodedPath) {
                    "/3/movie/12" -> """{"id":12,"title":"Lake","alternative_titles":{"titles":[{"title":"水"}]}}"""
                    "/3/movie/12/images" -> """{"id":12,"posters":[
                        {"width":10,"height":15,"file_path":"/first.jpg","iso_639_1":"en"},
                        {"width":30,"height":45,"file_path":"/second.jpg","iso_639_1":"zh"},
                        {"width":20,"height":30,"file_path":"/../token.jpg"}],
                        "logos":[{"width":180,"height":30,"file_path":"/logo.png"}],
                        "backdrops":[{"width":800,"height":480,"file_path":"/landscape.jpg"}]}"""
                    "/3/configuration" -> configuration
                    else -> error("Unexpected request")
                }
                respond(data, headers = json)
            }
        }).use {
            val provider = TmdbProvider(ProviderTransport(it)) { token }
            assertEquals(listOf("水"), provider.details(MediaKind.MOVIE, movie).screen?.aliases)
            val images = provider.gallery(MediaKind.MOVIE, movie)
            assertEquals(listOf("w342/second.jpg", "w342/first.jpg", "w780/landscape.jpg", "w154/logo.png"),
                images.map { image -> image.url.substringAfter("/t/p/") })
            assertTrue(images.none { image -> image.canPersist })
            assertEquals(24, provider.picture(images.last()).width)
            assertFailsWith<IllegalArgumentException> {
                provider.picture(images.first().copy(url = "https://other.test/t/p/w342/second.jpg"))
            }
            assertFailsWith<IllegalArgumentException> { provider.gallery(MediaKind.SERIES, movie) }
        }
    }

    @Test
    fun declinesUntrustedCdnAndCrossLinkedSeasons() = runTest {
        HttpClient(MockEngine { request ->
            val data = when (request.url.encodedPath) {
                "/3/tv/12/images" -> """{"id":12}"""
                "/3/configuration" -> configuration.replace("image.tmdb.org", "other.test")
                "/3/tv/12/season/2" -> """{"id":99,"season_number":2,"episodes":[]}"""
                else -> error("Unexpected request")
            }
            respond(data, headers = json)
        }).use {
            val provider = TmdbProvider(ProviderTransport(it)) { token }
            assertFailsWith<IllegalArgumentException> { provider.gallery(MediaKind.SERIES, item) }
            val season = ScreenSeason("88", 2, "S2", 0)
            val entry = item.copy(screen = ScreenInfo(seasonIndex = listOf(season)))
            assertFailsWith<IllegalArgumentException> { provider.season(entry, season) }
        }
    }
}

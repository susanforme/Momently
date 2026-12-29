package app.momently.data

import app.momently.data.providers.*
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class PublicCoversTest {
    private val recording = "738ce955-61a0-4202-bef5-e0d23dc2f9e6"
    private val release = "76df3287-6cda-33eb-8e9a-044b5e15ffdd"
    private val cover = "https://coverartarchive.org/release/$release/front-500"
    private val image = "mbid-$release/mbid-$release-829521842_thumb500.jpg"

    @Test
    fun gameSearchIsLocalAndAcceptsOnlyTheMatchingGameThumbnail() = runTest {
        var contacts = 0
        val thumbnail = "https://www.freetogame.com/g/540/thumbnail.jpg"
        val provider = FreeToGameProvider { url, params ->
            contacts++
            assertEquals("https://www.freetogame.com/api/games", url)
            assertTrue(params.isEmpty())
            """[
              {"id":5,"title":"Overwatch Arena","thumbnail":"$thumbnail","freetogame_profile_url":"https://www.freetogame.com/arena"},
              {"id":540,"title":"Overwatch","developer":"Blizzard","platform":"PC","short_description":"<b>Shooter</b>",
               "freetogame_profile_url":"https://www.freetogame.com/overwatch","thumbnail":"$thumbnail"},
              {"id":2,"title":"Overwatch","freetogame_profile_url":"https://www.freetogame.com.example.org/link"},
              {"id":3,"title":"Overwatch","freetogame_profile_url":"https://www.freetogame.com/game?token=private"},
              {"id":4,"title":"Other","freetogame_profile_url":"https://www.freetogame.com/other"}
            ]"""
        }
        assertTrue(provider.search(MediaKind.SERIES, "Overwatch", "zh").isEmpty())
        assertTrue(provider.search(MediaKind.GAME, "  ", "en").isEmpty())
        val hits = provider.search(MediaKind.GAME, " overWATCH ", "zh")
        assertEquals(1, contacts)
        assertEquals(listOf("540", "5"), hits.map { it.externalId })
        assertEquals("PC · Blizzard · Shooter", hits.first().description)
        assertEquals(thumbnail, hits.first().imageUrl)
        assertNull(hits.last().imageUrl)
        assertEquals(thumbnail, checkedCoverUrl(ArtworkSource.FREETOGAME, thumbnail))
        assertFailsWith<IllegalArgumentException> { checkedCoverUrl(ArtworkSource.FREETOGAME, "$thumbnail?private") }
    }

    @Test
    fun onlyFrontImagesOfActualReleasesAreProposed() = runTest {
        val http = MetadataHttp { url, parameters ->
            assertEquals("https://musicbrainz.org/ws/2/release", url)
            assertEquals(recording, parameters["recording"])
            assertEquals("25", parameters["limit"])
            """{"releases":[
              {"id":"$recording","title":"Hidden","cover-art-archive":{"front":true,"darkened":true}},
              {"id":"$recording","title":"Back only","cover-art-archive":{"back":true}},
              {"id":"not-an-id","title":"Invalid","cover-art-archive":{"front":true}},
              {"id":"$release","title":"Album","country":"US","date":"2023","cover-art-archive":{"front":true}},
              {"id":"$release","title":"Duplicate","cover-art-archive":{"front":true}}
            ]}"""
        }
        assertFailsWith<IllegalArgumentException> { availableReleases(http, "../private") }
        val edition = availableReleases(http, recording).single()
        assertEquals("2023 · US", edition.edition)
        assertEquals(cover, edition.imageUrl)
        assertEquals("https://musicbrainz.org/release/$release", edition.sourceUrl)
        assertEquals(cover, checkedCoverUrl(ArtworkSource.COVER_ART_ARCHIVE, cover))
    }

    @Test
    fun coverArchiveDelegationStaysOnTheSameReleaseAndNeverPersistsReplicaAddresses() = runTest {
        val replica = "https://dn711103.ca.archive.org/0/items/$image"
        val archive = "https://archive.org/download/$image"
        val seen = mutableListOf<String>()
        val bytes = byteArrayOf(3, 2, 1)
        HttpClient(MockEngine) {
            followRedirects = false
            engine {
                addHandler { request ->
                    seen += request.url.toString()
                    assertNull(request.headers[HttpHeaders.Authorization])
                    when (request.url.toString()) {
                        cover -> respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, archive))
                        archive -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, replica))
                        replica -> respond(bytes, headers = headersOf(HttpHeaders.ContentType, "image/jpeg"))
                        else -> error("Wrong destination")
                    }
                }
            }
        }.use {
            assertContentEquals(bytes, ProviderTransport(it).releaseCover(cover))
            assertEquals(listOf(cover, archive, replica), seen)
        }
    }

    @Test
    fun maliciousArchiveRedirectFailsBeforeSecondRequest() = runTest {
        val address = "https://archive.org/download/$image"
        for (bad in listOf(
            address.replace("archive.org", "archive.org.example.org"), address.replace(release, recording),
            address.replace("https:", "http:"), "$address?token=secret", "https://127.0.0.1/",
        )) {
            var calls = 0
            HttpClient(MockEngine) {
                followRedirects = false
                engine { addHandler {
                    calls++
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, bad))
                } }
            }.use {
                assertFailsWith<IllegalArgumentException> { ProviderTransport(it).releaseCover(cover) }
                assertEquals(1, calls)
            }
        }
    }
}

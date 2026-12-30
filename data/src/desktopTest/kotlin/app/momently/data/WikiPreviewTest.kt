package app.momently.data

import app.momently.data.providers.OnlineMetadata
import app.momently.data.providers.ProviderTransport
import app.momently.data.providers.loadWikiPreview
import app.momently.media.ArtworkSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class WikiPreviewTest {
    private val url = "https://thumb.wikimedia.org/wikipedia/commons/thumb/9/9d/Test_%281940%29.jpg/330px-Test_%281940%29.jpg"
    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val calls = mutableListOf<String>()

    private fun client(
        pageId: String = "Q42", license: String = "pd", attribution: String = "false", thumbnail: String = url,
    ) = HttpClient(MockEngine { request ->
        assertNull(request.headers[HttpHeaders.Authorization])
        calls += request.url.host
        val parameters = request.url.parameters
        when (request.url.host) {
            "www.wikidata.org" -> {
                assertEquals("Q42", parameters["ids"])
                assertEquals("enwiki", parameters["sitefilter"])
                respond("""{"entities":{"Q42":{"id":"Q42","type":"item",
                    "sitelinks":{"enwiki":{"site":"enwiki","title":"Test (film)"}}}}}""", headers = json)
            }
            "en.wikipedia.org" -> {
                assertEquals("Test (film)", parameters["titles"])
                assertEquals("free", parameters["pilicense"])
                respond("""{"query":{"pages":[{"ns":0,"pageimage":"Test_(1940).jpg",
                    "pageprops":{"wikibase_item":"$pageId"}}]}}""", headers = json)
            }
            "commons.wikimedia.org" -> {
                assertEquals("File:Test_(1940).jpg", parameters["titles"])
                respond("""{"query":{"pages":[{"ns":6,"title":"File:Test (1940).jpg","imagerepository":"local",
                    "imageinfo":[{"thumburl":"$thumbnail?utm_source=commons","extmetadata":{
                    "License":{"value":"$license"},"AttributionRequired":{"value":"$attribution"},
                    "Copyrighted":{"value":"False"},"Restrictions":{"value":""}}}]}]}}""", headers = json)
            }
            "thumb.wikimedia.org" -> {
                assertTrue(parameters.isEmpty())
                val bytes = ByteArrayOutputStream().also {
                    ImageIO.write(BufferedImage(330, 496, BufferedImage.TYPE_INT_RGB), "jpg", it)
                }.toByteArray()
                respond(bytes, headers = headersOf(HttpHeaders.ContentType, "image/jpeg"))
            }
            else -> error("Untrusted image origin")
        }
    })

    @Test
    fun resolvesOnlyTheLinkedItemAndReturnsAnExpiringPreview() = runTest {
        val service = OnlineMetadata(null) { client() }
        try {
            val art = assertNotNull(service.wikiPreview("Q42"))
            assertEquals(ArtworkSource.URL, art.source)
            assertEquals("Q42", art.linkedId)
            assertEquals(url, art.url)
            assertEquals(330, art.width)
            assertTrue(assertNotNull(art.expiresAtMillis) > System.currentTimeMillis())
            assertEquals(listOf("www.wikidata.org", "en.wikipedia.org", "commons.wikimedia.org", "thumb.wikimedia.org"), calls)
        } finally {
            service.close()
        }
    }

    @Test
    fun refusesUnverifiedPagesRestrictedImagesAndSubstitutedUrlsBeforeDownload() = runTest {
        client(pageId = "Q43").use {
            val transport = ProviderTransport(it)
            assertNull(loadWikiPreview(transport, "Q42|Q43"))
            assertTrue(calls.isEmpty())
            assertNull(loadWikiPreview(transport, "Q42"))
            assertEquals(2, calls.size)
        }
        for (candidate in listOf(
            client(license = "cc-by-sa-4.0"),
            client(attribution = "true"),
            client(thumbnail = url.replace("thumb.wikimedia.org", "thumb.wikimedia.org.example.org")),
            client(thumbnail = url.replace("Test", "Other")),
        )) candidate.use {
            assertNull(loadWikiPreview(ProviderTransport(it), "Q42"))
        }
        assertFalse("thumb.wikimedia.org" in calls)
    }
}

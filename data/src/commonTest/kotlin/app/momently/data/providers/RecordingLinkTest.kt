package app.momently.data.providers

import app.momently.media.ProviderId
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class RecordingLinkTest {
    @Test fun directRecordingUsesOneIdAndIncludesThePrimaryArtist() = runTest {
        val id = "1593ac88-15c8-4358-b269-582c6455b504"
        val http = MetadataHttp { url, params ->
            assertEquals("https://musicbrainz.org/ws/2/recording/$id", url)
            assertEquals(mapOf("fmt" to "json", "inc" to "artist-credits"), params)
            """{"id":"$id","title":"Nightfall","artist-credit":[{"name":"Solo"}]}"""
        }
        val result = lookupRecording(http, id)
        assertEquals("Solo", result.artist)
        assertEquals("Nightfall", result.candidate.title)
        assertEquals(ProviderId.MUSICBRAINZ, result.candidate.provider)
        assertEquals("https://musicbrainz.org/recording/$id", result.candidate.sourceUrl)
        assertFailsWith<IllegalArgumentException> { lookupRecording(http, "$id?token=private") }
        assertFailsWith<IllegalArgumentException> {
            lookupRecording({ _, _ -> """{"id":"2593ac88-15c8-4358-b269-582c6455b504","title":"Other"}""" }, id)
        }
    }
}

package app.momently.data

import app.momently.data.providers.MetadataHttp
import app.momently.data.providers.recordingPositions
import app.momently.data.providers.recordingReleases
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class RecordingReleaseTest {
    private val recording = "1593ac88-15c8-4358-b269-582c6455b504"
    private val otherRecording = "46a21b43-c4fc-4b39-8b33-79455b5bc6da"
    private val release = "e11dda9c-96ba-4764-bc49-f2a76ac59cf0"
    private val anotherRelease = "33c3c98e-4871-4a8b-96ba-dfd702a9466c"
    private val endpoint = "https://musicbrainz.org/ws/2/release"

    private fun candidate(id: String) = MetadataCandidate(
        ProviderId.MUSICBRAINZ, id, "Remote title", "", "und", "https://musicbrainz.org/recording/$id",
    )

    @Test
    fun browseAdvancesByRawRowsAndKeepsTheEditionAndCreditedNames() = runBlocking {
        val row = """{"id":"$release","title":"B &amp; C","date":"2002-01","country":"US",
            "disambiguation":"Deluxe","artist-credit":[{"name":"A","joinphrase":" feat. ","artist":{"name":"Alice"}},
            {"artist":{"name":"Bob"}}]}"""
        val rows = listOf(
            row.replace(release, release.uppercase()), row, "null",
            row.replace(release, "invalid"), row.replace("B &amp; C", "  "),
            row.replace("B &amp; C", "x".repeat(MAX_MUSIC_LABEL + 1)),
            """{"id":"$anotherRelease","title":"No credit","artist-credit":[]}""",
            """{"id":"$anotherRelease","title":true,"artist-credit":[{"name":"Bob"}]}""",
            """{"id":"$anotherRelease","title":"Fake","artist-credit":[{"name":123}]}""",
            """{"id":"$anotherRelease","title":"Fake","artist-credit":[{"artist":{"name":true}}]}""",
        )
        val requests = mutableListOf<String>()
        val http = MetadataHttp { url, params ->
            assertEquals(endpoint, url)
            val offset = params.getValue("offset")
            requests.add(offset)
            assertEquals(mapOf("recording" to recording, "fmt" to "json", "limit" to "25",
                "inc" to "artist-credits", "offset" to offset), params)
            val items = when (offset) {
                "0" -> rows.joinToString(",")
                rows.size.toString() -> row.replace(release, anotherRelease).replace("Deluxe", "Reissue")
                else -> error("Unexpected offset")
            }
            """{"release-offset":$offset,"release-count":${rows.size + 1},"releases":[$items]}"""
        }
        val first = recordingReleases(http, recording, 0)
        val expected = RecordingRelease(release, "B & C", "A feat. Bob", "2002-01 · US · Deluxe")
        assertEquals(listOf(expected), first.entries)
        assertEquals(rows.size, first.nextOffset)
        val last = recordingReleases(http, recording, assertNotNull(first.nextOffset))
        assertEquals(listOf(expected.copy(id = anotherRelease, edition = "2002-01 · US · Reissue")), last.entries)
        assertNull(last.nextOffset)
        assertEquals(listOf("0", rows.size.toString()), requests)
    }

    @Test
    fun rejectsInvalidRequestIdentifiersAndUnusablePageBoundaries() = runBlocking {
        val noRequest = MetadataHttp { _, _ -> error("Invalid input made a request") }
        for (offset in listOf(-1, 10001)) {
            assertFailsWith<IllegalArgumentException> { recordingReleases(noRequest, recording, offset) }
        }
        assertFailsWith<IllegalArgumentException> { recordingReleases(noRequest, "$recording?extra", 0) }
        assertFailsWith<IllegalArgumentException> { recordingPositions(noRequest, "invalid", release) }
        assertFailsWith<IllegalArgumentException> { recordingPositions(noRequest, recording, "../$release") }

        val wrongOffset = MetadataHttp { _, _ -> """{"release-offset":0,"release-count":50,"releases":[]}""" }
        assertFailsWith<IllegalStateException> { recordingReleases(wrongOffset, recording, 25) }
        val negative = MetadataHttp { _, _ -> """{"release-offset":0,"release-count":-1,"releases":[]}""" }
        assertFailsWith<IllegalStateException> { recordingReleases(negative, recording, 0) }
        val oversized = MetadataHttp { _, _ ->
            """{"release-offset":0,"release-count":26,"releases":[${List(26) { "{}" }.joinToString(",")}]}"""
        }
        assertFailsWith<IllegalStateException> { recordingReleases(oversized, recording, 0) }
        // A provider can return a short or empty page even if it reports more results.
        assertEquals(ReleasePage(emptyList(), null), recordingReleases(wrongOffset, recording, 0))
    }

    @Test
    fun positionsIdentifyTheExactRecordingAcrossDiscsAndIgnorePrintedNumbers() = runBlocking {
        fun track(position: String, id: String = recording) =
            """{"number":"A7","position":$position,"recording":{"id":"$id"}}"""
        val http = MetadataHttp { url, params ->
            assertEquals("$endpoint/$release", url)
            assertEquals(mapOf("inc" to "recordings", "fmt" to "json"), params)
            """{"id":"$release","media":[
                {"position":1,"tracks":[${track("1", otherRecording)},${track("4")},${track("4")},null]},
                {"position":2,"tracks":[${track("0")},${track("-2")},${track("2")},${track("3")},
                  ${track("2147483648")},{"number":"5","recording":{"id":"$recording"}},{"position":8}]},
                {"position":0,"tracks":[${track("1")}]},{"tracks":[${track("2")}]},{"position":3}
            ]}"""
        }
        assertEquals(listOf(TrackLocation(1, 4), TrackLocation(2, 2), TrackLocation(2, 3)),
            recordingPositions(http, recording, release))
        val mismatch = MetadataHttp { _, _ -> """{"id":"$anotherRelease","media":[]}""" }
        assertFailsWith<IllegalStateException> { recordingPositions(mismatch, recording, release) }
        Unit
    }

    @Test
    fun changedRemovedAndTrashedRecordingLinksCannotCommitAnOlderSelection() = runBlocking {
        val dir = Files.createTempDirectory("momently-recording-releases")
        val db = dir.resolve("library.db")
        val library = openMediaLibrary(db)
        try {
            val music = library.music
            val draft = SongDraft("Local", "My artist", "First album", track = 5, rating = 17, note = "Private", disc = 1)
            val id = music.addSong(draft, candidate(recording))
            val ref = MediaRef(MediaKind.MUSIC, id)
            music.logListen(id, LocalDate(2024, 1, 2), "First listen")
            val original = music.songs.first().single()
            suspend fun applySelection() = music.addRelease(id, "Various", "Compilation", 2, 7, expectedRecording = recording)

            library.enrichment.link(ref, candidate(otherRecording))
            assertFailsWith<IllegalStateException> { applySelection() }
            assertEquals(listOf(candidate(otherRecording)), library.enrichment.links(ref).first())
            library.enrichment.unlink(ref, ProviderId.MUSICBRAINZ)
            assertFailsWith<IllegalStateException> { applySelection() }
            library.enrichment.link(ref, candidate(recording))
            library.management.trash(setOf(ref))
            assertFailsWith<IllegalStateException> { applySelection() }
            library.management.restore(setOf(ref))
            assertEquals(original, music.songs.first().single())

            applySelection()
            assertFailsWith<IllegalStateException> { applySelection() }
            val expanded = music.songs.first().single()
            assertEquals(original, expanded.copy(releases = emptyList()))
            val extra = expanded.releases.single()
            assertEquals("Compilation", extra.album)
            assertEquals("Various", extra.artist)
            assertEquals(2, extra.disc)
            assertEquals(7, extra.track)
            assertEquals(listOf(candidate(recording)), library.enrichment.links(ref).first())
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}

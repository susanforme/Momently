package app.momently.data

import app.momently.data.providers.MetadataHttp
import app.momently.data.providers.tvMazePoster
import app.momently.data.providers.MusicBrainzProvider
import app.momently.data.providers.TvMazeProvider
import app.momently.data.providers.WikidataProvider
import app.momently.media.MediaKind
import app.momently.media.ProviderBusyException
import app.momently.media.ProviderId
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProviderTest {
    @Test
    fun wikidataUsesDisplayLanguageAndValidatesItemsAcrossMediaKinds() = runTest {
        val provider = WikidataProvider { url, parameters ->
            assertEquals("https://www.wikidata.org/w/api.php", url)
            assertEquals("wbsearchentities", parameters["action"])
            assertEquals("三体", parameters["search"])
            assertEquals("zh-hans", parameters["language"])
            assertEquals("zh-hans", parameters["uselang"])
            assertEquals("item", parameters["type"])
            """{"search":[
              {"id":"Q42","display":{"label":{"language":"zh-hans","value":"三体"},
                "description":{"value":"示例"}},"url":"https://bad.example"},
              {"id":"Q42","label":"Duplicate"},
              {"id":"Q1/../../","label":"Invalid ID"},
              {"id":"Q11","label":null},
              {"id":"Q12","label":"Fallback","description":"Plain text"}
            ]}"""
        }
        for (kind in MediaKind.entries) {
            val hits = provider.search(kind, " 三体 ", "zh-CN")
            assertEquals(listOf("Q42", "Q12"), hits.map { it.externalId })
            assertEquals(ProviderId.WIKIDATA, hits.first().provider)
            assertEquals("三体", hits.first().title)
            assertEquals("示例", hits.first().description)
            assertEquals("zh-hans", hits.first().language)
            assertEquals("https://www.wikidata.org/wiki/Q42", hits.first().sourceUrl)
            assertEquals("Fallback", hits.last().title)
        }
    }

    @Test
    fun wikidataLimitsLargeResponses() = runTest {
        val rows = (1..30).joinToString { """{"id":"Q$it","label":"Name"}""" }
        val provider = WikidataProvider { _, parameters ->
            assertEquals("en", parameters["language"])
            assertEquals("12", parameters["limit"])
            """{"search":[$rows]}"""
        }
        assertEquals(12, provider.search(MediaKind.MOVIE, "Name", "en-US").size)
    }

    @Test
    fun tvmazeStripsMarkupAndRestrictsImageOriginAndFormat() = runTest {
        val poster = "https://static.tvmaze.com/uploads/images/medium_portrait/504/1262352.jpg"
        val provider = TvMazeProvider { url, parameters ->
            assertEquals("https://api.tvmaze.com/search/shows", url)
            assertEquals(mapOf("q" to "Dark"), parameters)
            """[
              {"show":{"id":17861,"name":"Dark","premiered":"2017-12-01","image":{"medium":"$poster"},
                       "summary":"<p><b>One</b> &amp; two</p>","url":"https://bad.example"}},
              {"show":{"id":2,"name":"Other","image":{"medium":"https://static.tvmaze.com.evil.example/image.jpg"}}},
              {"show":{"id":3,"name":"More","image":{"medium":"$poster?token=bad"}}},
              {"show":{"id":4,"name":"Missing","image":null}},
              {"show":{"id":5,"name":"Unsupported","image":{"medium":"https://static.tvmaze.com/uploads/images/medium_portrait/504/1262352.webp"}}},
              {"show":{"id":-2,"name":"Invalid"}}
            ]"""
        }
        val hits = provider.search(MediaKind.SERIES, " Dark ", "zh")
        assertEquals(5, hits.size)
        assertEquals(ProviderId.TVMAZE, hits.first().provider)
        assertEquals("2017-12-01 · One & two", hits.first().description)
        assertEquals("und", hits.first().language)
        assertEquals("https://www.tvmaze.com/shows/17861", hits.first().sourceUrl)
        assertEquals(poster, hits.first().imageUrl)
        hits.drop(1).forEach { assertNull(it.imageUrl) }
    }

    @Test
    fun tvmazeUsesCanonicalOriginalWhenPreviewIsMissing() = runTest {
        val root = "https://static.tvmaze.com/uploads/images"
        val preview = "$root/medium_portrait/123/456.jpg"
        val original = "$root/original_untouched/123/456.png"
        val provider = TvMazeProvider { _, _ ->
            """[
              {"show":{"id":1,"name":"A","image":{"medium":"$preview","original":"$original"}}},
              {"show":{"id":2,"name":"B","image":{"medium":null,"original":"$original"}}},
              {"show":{"id":3,"name":"C","image":{"original":"$original?token=secret"}}},
              {"show":{"id":4,"name":"D","image":{"original":"https://other.example/123/456.png"}}}
            ]"""
        }
        val hits = provider.search(MediaKind.SERIES, "Test", "en")
        assertEquals(listOf(preview, original, null, null), hits.map { it.imageUrl })
        val link = with(hits[1]) {
            PortableLink("SERIES", "owner", "TVMAZE", externalId, title, description, language, sourceUrl, imageUrl)
        }
        val cover = PortableCover("SERIES", "owner", "TVMAZE", original, 640, 960, null)
        PortableArtwork(listOf(link), listOf(cover)).validate(mapOf("SERIES" to setOf("owner")), true)
    }

    @Test
    fun tvmazePosterLookupUsesOnlyTheExactBoundShowId() = runTest {
        val poster = "https://static.tvmaze.com/uploads/images/medium_portrait/12/34.jpg"
        val http = MetadataHttp { url, params ->
            assertTrue(url in listOf("https://api.tvmaze.com/shows/12", "https://api.tvmaze.com/shows/13"))
            assertTrue(params.isEmpty())
            """{"id":12,"image":{"medium":"$poster"}}"""
        }
        assertEquals(poster, tvMazePoster(http, "12"))
        assertNull(tvMazePoster(http, "13"))
        assertFailsWith<IllegalArgumentException> { tvMazePoster(http, "../12") }
    }

    @Test
    fun musicBrainzKeepsQueryLiteralAndReadsArtistCredits() = runTest {
        val mbid = "738ce955-61a0-4202-bef5-e0d23dc2f9e6"
        val provider = MusicBrainzProvider { url, parameters ->
            assertEquals("https://musicbrainz.org/ws/2/recording", url)
            assertEquals("""recording:"A\" OR artist:B\\C""" + '"', parameters["query"])
            assertEquals("json", parameters["fmt"])
            """{"recordings":[
              {"id":"$mbid","title":"Title","first-release-date":"2024","disambiguation":"Live",
               "artist-credit":[{"name":"Artist A","joinphrase":" & "},{"artist":{"name":"Artist B"}}]},
              {"id":"$mbid","title":"Duplicate"},
              {"id":"bogus","title":"Invalid ID"}
            ]}"""
        }
        val result = provider.suggestions(MediaKind.MUSIC, """A" OR artist:B\C""", "en").single()
        assertEquals("Artist A", result.artist)
        val hit = result.candidate
        assertEquals(ProviderId.MUSICBRAINZ, hit.provider)
        assertEquals("https://musicbrainz.org/recording/$mbid", hit.sourceUrl)
        assertEquals("Artist A & Artist B · 2024 · Live", hit.description)
        assertNull(hit.imageUrl)
    }

    @Test
    fun irrelevantSearchesStayOfflineAndErrorsAreNotEmptyResults() = runTest {
        val offline = MetadataHttp { _, _ -> error("Unexpected network request") }
        assertTrue(MusicBrainzProvider(offline).search(MediaKind.GAME, "Title", "en").isEmpty())
        assertTrue(TvMazeProvider(offline).search(MediaKind.MOVIE, "Title", "zh").isEmpty())
        assertTrue(WikidataProvider(offline).search(MediaKind.MOVIE, "  ", "zh").isEmpty())
        assertFailsWith<IllegalStateException> {
            WikidataProvider { _, _ -> """{"error":{"code":"badvalue"}}""" }
                .search(MediaKind.MOVIE, "Title", "en")
        }
        assertFailsWith<ProviderBusyException> {
            MusicBrainzProvider { _, _ -> throw ProviderBusyException() }
                .search(MediaKind.MUSIC, "Title", "en")
        }
    }
}

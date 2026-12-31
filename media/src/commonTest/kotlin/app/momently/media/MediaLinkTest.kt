package app.momently.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediaLinkTest {
    private val mbid = "90e9917a-4e9f-4d11-9b2c-3b56c918e8cf"

    @Test fun extractsOnlyProviderKindAndIdentityFromSharedPages() {
        val steam = MediaLink(MediaKind.GAME, ProviderId.STEAM, "620")
        val movie = MediaLink(MediaKind.MOVIE, ProviderId.TMDB, "157336")
        val series = MediaLink(MediaKind.SERIES, ProviderId.TMDB, "70523")
        val maze = MediaLink(MediaKind.SERIES, ProviderId.TVMAZE, "17861")
        val recording = MediaLink(MediaKind.MUSIC, ProviderId.MUSICBRAINZ, mbid)
        for ((input, expected) in listOf(
            "https://store.steampowered.com/app/620" to steam,
            "  HTTPS://STORE.STEAMPOWERED.COM/app/620/Portal_2/?snr=1%2F2&l=schinese#reviews  " to steam,
            "https://www.themoviedb.org/movie/157336-interstellar?language=zh-CN" to movie,
            "https://themoviedb.org/movie/157336-星际穿越/" to movie,
            "https://www.themoviedb.org/tv/70523-dark" to series,
            "https://themoviedb.org/tv/70523/?ref=one#two" to series,
            "https://www.tvmaze.com/shows/17861/dark" to maze,
            "https://tvmaze.com/shows/17861/" to maze,
            "https://musicbrainz.org/recording/${mbid.uppercase()}/?foo=bar" to recording,
        )) {
            assertTrue(MediaLink.looksLikeLink(input), input)
            assertEquals(expected, MediaLink.parse(input), input)
        }
    }

    @Test fun rejectsUntrustedHostsTraversalAndMalformedOrUnsupportedIdentities() {
        for (input in listOf(
            "http://store.steampowered.com/app/620",
            "https://store.steampowered.com.fake.org/app/620",
            "https://store.steampowered.com@evil.test/app/620",
            "https://user:secret@store.steampowered.com/app/620",
            "https://store.steampowered.com:443/app/620",
            "https://store.steampowered.com%2fevil/app/620",
            "https://store.steampowered.com\\@evil.test/app/620",
            "https://store.steampowered.com/app/%36%32%30",
            "https://store.steampowered.com/app/620/Portal%2F2/",
            "https://store.steampowered.com/app/620/../",
            "https://store.steampowered.com/app/620//",
            "https://store.steampowered.com/app/0620/",
            "https://store.steampowered.com/app/4294967296/",
            "https://store.steampowered.com/sub/620/",
            "https://themoviedb.org/movie/0",
            "https://themoviedb.org/movie/1-",
            "https://www.themoviedb.org/tv/70523-dark/season/1",
            "https://www.themoviedb.org/tv/70\n523-dark",
            "https://www.tvmaze.com/shows/17861/dark/episodes",
            "https://www.tvmaзe.com/shows/17861",
            "https://musicbrainz.org/recording/bad-id",
            "https://musicbrainz.org/release/$mbid",
        )) {
            assertTrue(MediaLink.looksLikeLink(input), input)
            assertNull(MediaLink.parse(input), input)
        }
    }

    @Test fun malformedAndUnsupportedLinksMustNotFallBackToTitleSearch() {
        for (input in listOf(
            "store.steampowered.com/app/620", "//invalid.test/a", "example.org", "foo.example:8080",
            "https%3A%2F%2Fexample.org", "https:/localhost", "steam://run/620", "ftp:example", "file:///tmp/name",
            "javascript: alert(1)", "DATA:text/plain,secret", "mailto:owner@example.org", "127.0.0.1:3000",
            "https : //evil.test", "点击 https://example.org 查看", "例子。测试/名称",
        )) {
            assertTrue(MediaLink.looksLikeLink(input), input)
            assertNull(MediaLink.parse(input), input)
        }
    }

    @Test fun plainTitlesRemainSearchable() {
        for (input in listOf("Dune: Part Two", "Re:Zero", "NieR:Automata", "Portal 2", "Mr. Robot", "星际穿越", "暗黑", "S.T.A.L.K.E.R.", "AC/DC", "620")) {
            assertFalse(MediaLink.looksLikeLink(input), input)
            assertNull(MediaLink.parse(input), input)
        }
    }
}

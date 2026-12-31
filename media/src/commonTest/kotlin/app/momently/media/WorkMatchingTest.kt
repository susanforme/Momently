package app.momently.media

import kotlin.test.*

class WorkMatchingTest {
    private val movie = WorkKey(MediaKind.MOVIE, "星际穿越", id = "local",
        aliases = setOf("Interstellar"), year = 2014, creator = "Christopher Nolan")
    private val remote = movie.copy(id = "remote", title = "星際穿越", aliases = emptySet())
    private val tmdb = mapOf(ProviderId.TMDB to "157336")

    @Test
    fun titleVariantsOnlyProposeReview() {
        assertEquals(WorkMatch.LIKELY, matchWorks(movie, remote))
        val alias = remote.copy(title = "ＩＮＴＥＲ－ＳＴＥＬＬＡＲ（２０１４）", year = null, creator = "")
        assertEquals(WorkMatch.LIKELY, matchWorks(movie, alias))
        assertEquals(WorkMatch.POSSIBLE, matchWorks(movie, alias.copy(title = " Inter stellar ")))
        assertEquals(WorkMatch.DIFFERENT, matchWorks(movie, alias.copy(title = "Interstellar (2024)")))
        assertEquals(WorkMatch.DIFFERENT, matchWorks(movie, remote.copy(creator = "Other")))
        assertEquals(WorkMatch.DIFFERENT, matchWorks(movie, remote.copy(kind = MediaKind.SERIES)))
        assertEquals(WorkMatch.DIFFERENT, matchWorks(remote.copy(title = ".!"), remote.copy(title = "!", id = "")))
    }

    @Test
    fun idsAreScopedAndConflictsNeverAutoMatch() {
        val local = movie.copy(external = tmdb)
        val renamed = remote.copy(title = "Different", year = 2022, external = tmdb)
        assertEquals(WorkMatch.SAME, matchWorks(local, renamed))
        assertEquals(WorkMatch.DIFFERENT, matchWorks(local, renamed.copy(kind = MediaKind.SERIES)))
        assertEquals(WorkMatch.SAME, matchWorks(movie, movie.copy(title = "New", year = 2023)))
        val conflicting = remote.copy(external = mapOf(ProviderId.TMDB to "1"))
        assertEquals(WorkMatch.CONFLICT, matchWorks(local, conflicting))
        assertEquals(WorkMatch.CONFLICT, matchWorks(local, conflicting.copy(id = local.id, title = "Renamed")))
        val wiki = ProviderId.WIKIDATA to "Q42"
        assertEquals(WorkMatch.CONFLICT, matchWorks(local.copy(external = tmdb + wiki),
            conflicting.copy(external = conflicting.external + wiki)))
        assertEquals(WorkMatch.DIFFERENT, matchWorks(local, renamed.copy(external = mapOf(ProviderId.WIKIDATA to "157336"))))
    }

    @Test
    fun gameVersionAndPlatformStaySeparateEvenWithSharedAppId() {
        val steam = WorkKey(MediaKind.GAME, "Ice", id = "a", platform = "PC", edition = "Gold",
            external = mapOf(ProviderId.STEAM to "123"))
        val linked = steam.copy(id = "b", title = "冰", platform = " pc ")
        assertEquals(WorkMatch.SAME, matchWorks(steam, linked))
        assertEquals(WorkMatch.DIFFERENT, matchWorks(steam, linked.copy(platform = "Switch")))
        assertEquals(WorkMatch.DIFFERENT, matchWorks(steam, linked.copy(edition = "Standard")))
        assertEquals(WorkMatch.DIFFERENT, matchWorks(steam, linked.copy(edition = "")))
        for (role in listOf("DLC_OF", "EDITION_OF", "REMAKE_OF")) {
            val derived = linked.copy(roles = setOf(role))
            assertEquals(WorkMatch.DIFFERENT, matchWorks(steam, derived))
            assertEquals(WorkMatch.SAME, matchWorks(steam.copy(roles = setOf(role)), derived))
            assertEquals(WorkMatch.CONFLICT, matchWorks(steam, derived.copy(id = steam.id)))
        }
        assertEquals(WorkMatch.SAME, matchWorks(steam, linked.copy(roles = setOf("OTHER_PLATFORM"))))
        val manual = steam.copy(id = "c", external = emptyMap(), creator = "Studio")
        assertEquals(WorkMatch.DIFFERENT, matchWorks(manual, manual.copy(id = "d", creator = "Developer")))
    }

    @Test
    fun explicitMusicPositionsAndArtistsAreRespected() {
        val song = SongDraft("Ice", "Band", "Album", track = 4, disc = 1).workKey()
        assertEquals(WorkMatch.LIKELY, matchWorks(song, song.copy(creator = "band")))
        for (other in listOf(song.copy(disc = 2), song.copy(track = null), song.copy(album = "Other"),
            song.copy(creator = "Other"))) assertEquals(WorkMatch.DIFFERENT, matchWorks(song, other))
    }

    @Test
    fun explicitEvidenceChoiceAndOrderAreHonored() {
        val strict = MatchPolicy(mode = MatchMode.STRICT)
        assertEquals(WorkMatch.DIFFERENT, matchWorks(movie, remote, strict))
        assertEquals(WorkMatch.SAME, matchWorks(movie.copy(external = tmdb), remote.copy(external = tmdb), strict))
        fun policy(vararg fields: MatchField) = MatchPolicy(MatchMode.CUSTOM, mapOf(movie.kind to fields.toList()))
        val partial = remote.copy(year = null)
        assertEquals(WorkMatch.POSSIBLE, matchWorks(movie, partial, policy(MatchField.YEAR, MatchField.CREATOR)))
        assertEquals(WorkMatch.LIKELY, matchWorks(movie, partial, policy(MatchField.CREATOR, MatchField.YEAR)))
        assertEquals(WorkMatch.LIKELY, matchWorks(movie, remote.copy(year = 2025), policy(MatchField.CREATOR)))
        assertEquals(WorkMatch.POSSIBLE, matchWorks(movie, remote, policy()))
    }

    @Test
    fun localScreenAliasesAndFactsApplyToSeries() {
        val show = WorkKey(MediaKind.SERIES, "剧集")
        val source = MetadataCandidate(ProviderId.TMDB, "123", "Show", "", "zh", "",
            screen = ScreenInfo(original = "Original", date = "2025-04-02", creators = "Someone",
                countries = "CN", aliases = listOf("Second name")))
        val enriched = show.withSources(listOf(source))
        val manual = show.copy(title = "Second Name", year = 2025, creator = "Someone", country = "CN")
        assertEquals(WorkMatch.LIKELY, matchWorks(enriched, manual))
        assertEquals(WorkMatch.DIFFERENT, matchWorks(enriched, manual.copy(country = "US")))
        assertEquals(WorkMatch.DIFFERENT, matchWorks(enriched, manual.copy(year = 2026)))
    }

    @Test
    fun scansIncludeAllCandidatesOnlyOnceAndRespectLimitAndStrictMode() {
        val items = listOf(movie, remote, movie.copy(id = "another"))
        assertEquals(3, scanWorkMatches(items, MatchPolicy(ask = false)).size)
        assertEquals(1, scanWorkMatches(items, limit = 1).size)
        assertTrue(scanWorkMatches(items, MatchPolicy(MatchMode.STRICT)).isEmpty())
        val sameSource = items.map { it.copy(external = tmdb) }
        assertEquals(3, scanWorkMatches(sameSource).size)
        assertEquals(3, scanWorkMatches(sameSource, MatchPolicy(MatchMode.STRICT)).size)
    }
}

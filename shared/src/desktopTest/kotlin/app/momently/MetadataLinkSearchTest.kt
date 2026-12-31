package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class MetadataLinkSearchTest {
    private class Catalog : MetadataService {
        val requests = CopyOnWriteArrayList<String>()
        var connected = true

        override suspend fun hasTmdbToken() = connected
        override suspend fun tmdbDetails(kind: MediaKind, selected: MetadataCandidate): MetadataCandidate {
            requests.add("TMDB/$kind/${selected.externalId}")
            return selected.copy(title = "Catalog title", screen = ScreenInfo(complete = true))
        }

        override suspend fun steamDetails(id: String, language: String): EntrySuggestion {
            requests.add("STEAM/GAME/$id")
            return EntrySuggestion(checkNotNull(GamePage.Steam.resolve(id)).copy(title = "Catalog title"))
        }

        override suspend fun tvMazeDetails(id: String): MetadataCandidate {
            requests.add("TVMAZE/SERIES/$id")
            return MetadataCandidate(ProviderId.TVMAZE, id, "Catalog title", "", "und", "https://www.tvmaze.com/shows/$id")
        }

        override suspend fun musicBrainzRecording(id: String): EntrySuggestion {
            requests.add("MUSICBRAINZ/MUSIC/$id")
            return EntrySuggestion(MetadataCandidate(ProviderId.MUSICBRAINZ, id, "Catalog title", "Artist", "und",
                "https://musicbrainz.org/recording/$id"))
        }

        override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate> {
            requests.add("Unexpected title search")
            return emptyList()
        }

        override suspend fun download(source: ArtworkSource, url: String): Artwork = error("Unexpected image request")
    }

    private fun ComposeUiTest.enabled(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    private fun review(
        kind: MediaKind,
        id: String?,
        config: (Catalog, DataPreferences) -> Unit = { _, _ -> },
        action: ComposeUiTest.(Catalog) -> Unit,
    ) {
        val folder = Files.createTempDirectory("source-link")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val ref = runBlocking {
                MediaRef(kind, when (kind) {
                    MediaKind.MOVIE -> library.movies.addMovie("Local", null, null, null)
                    MediaKind.SERIES -> library.series.addSeries(SeriesDraft("Local"))
                    MediaKind.GAME -> library.games.saveGame(null, GameDraft("Local"))
                    MediaKind.MUSIC -> library.music.addSong(SongDraft("Local", "Artist"))
                })
            }
            val appearance = AppearanceState(object : AppearanceStore {
                override fun read(key: String): String? = null
                override fun write(key: String, value: String) = Unit
            })
            val service = Catalog()
            config(service, appearance.data)
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalAppearance provides appearance) {
                        MomentlyTheme {
                            Column { MetadataPanel(ref, "Local", library.enrichment, service) { null } }
                        }
                    }
                }
                enabled("metadataOpen").performClick()
                action(service)
                if (id != null) {
                    assertTrue(runBlocking { library.enrichment.links(ref).first().isEmpty() })
                    enabled("metadataLink-$id").performScrollTo().performClick()
                    enabled("metadataUnlink-$id")
                }
            }
            val links = runBlocking { library.enrichment.links(ref).first() }
            if (id == null) assertTrue(links.isEmpty()) else {
                val saved = links.single()
                assertEquals(id, saved.externalId)
                assertFalse('?' in saved.sourceUrl || '#' in saved.sourceUrl)
                if (saved.provider == ProviderId.STEAM) assertEquals(GamePage.Steam.resolve(id), saved)
                if (saved.provider == ProviderId.TMDB) assertEquals(true, saved.screen?.complete)
            }
            assertTrue(service.requests.size <= 1)
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    private fun direct(kind: MediaKind, provider: ProviderId, id: String, address: String) = review(kind, id) { service ->
        enabled("metadataProvider-WIKIDATA").performScrollTo().performClick()
        enabled("metadataQuery").performTextReplacement("$address?utm_source=" + "x".repeat(320) + "#share")
        onNodeWithTag("metadataLinkHint").assertTextContains(id, substring = true)
        assertTrue(service.requests.isEmpty())
        enabled("metadataSearch").performScrollTo().performClick()
        enabled("metadataLink-$id")
        onNodeWithText("Catalog title").assertExists()
        assertEquals(listOf("$provider/$kind/$id"), service.requests.toList())
    }

    @Test fun gameLinksCanonicalizeTheSelectedApp() = direct(MediaKind.GAME, ProviderId.STEAM, "620",
        "https://store.steampowered.com/app/620/Portal_2/")

    @Test fun movieDetailsAreLookedUpOnlyOnce() = direct(MediaKind.MOVIE, ProviderId.TMDB, "157336",
        "https://www.themoviedb.org/movie/157336-interstellar")

    @Test fun showLinkBypassesTitleSearch() = direct(MediaKind.SERIES, ProviderId.TVMAZE, "17861",
        "https://www.tvmaze.com/shows/17861/dark")

    @Test fun recordingLinkBypassesTitleSearch() {
        val id = "738ce955-61a0-4202-bef5-e0d23dc2f9e6"
        direct(MediaKind.MUSIC, ProviderId.MUSICBRAINZ, id, "https://musicbrainz.org/recording/$id")
    }

    @Test fun unsupportedMismatchedDisabledAndDisconnectedLinksStayLocal() = review(MediaKind.SERIES, null,
        config = { service, prefs ->
            service.connected = false
            prefs.select(MediaKind.SERIES, listOf(ProviderId.TMDB, ProviderId.WIKIDATA))
        }) { service ->
        for (address in listOf("https://unsupported.example/shows/123", "https://www.themoviedb.org/movie/42",
            "https://www.tvmaze.com/shows/17861/dark")) {
            enabled("metadataQuery").performTextReplacement(address)
            onNodeWithTag("metadataLinkProblem").assertExists()
            onNodeWithTag("metadataSearch").assertDoesNotExist()
        }
        enabled("metadataQuery").performTextReplacement("https://www.themoviedb.org/tv/215")
        onNodeWithTag("tmdbSetup").assertExists()
        onNodeWithTag("metadataSearch").assertDoesNotExist()
        assertTrue(service.requests.isEmpty())
    }

    @Test fun enabledWikiDoesNotAuthorizeSteamLinks() = review(MediaKind.GAME, null,
        config = { _, prefs -> prefs.select(MediaKind.GAME, listOf(ProviderId.WIKIDATA)) }) { service ->
        enabled("metadataQuery").performTextReplacement("https://store.steampowered.com/app/620/Portal_2/")
        onNodeWithTag("metadataLinkProblem").assertExists()
        onNodeWithTag("metadataSearch").assertDoesNotExist()
        assertTrue(service.requests.isEmpty())
    }

    @Test fun offlineSteamPageFieldStripsTrackingWithoutFetchingDetails() = review(MediaKind.GAME, "620",
        config = { _, prefs -> prefs.select(MediaKind.GAME, emptyList()) }) { service ->
        val url = "https://store.steampowered.com/app/620/Portal_2/?utm_source=share#app"
        enabled("metadataQuery").performTextReplacement(url)
        onNodeWithTag("metadataLinkProblem").assertExists()
        onNodeWithTag("metadataSearch").assertDoesNotExist()
        enabled("metadataProvider-STEAM").performScrollTo().performClick()
        enabled("gamePageReference").performTextReplacement(url)
        enabled("metadataLink-620")
        assertTrue(service.requests.isEmpty())
    }
}

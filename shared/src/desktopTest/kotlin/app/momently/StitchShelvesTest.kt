package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class StitchShelvesTest {
    @Test
    fun listCaptionUsesTheLatestDatedCutAndNeverGuessesBetweenEditions() {
        val first = MovieEdition("one", EditionDraft("Cinema", 118))
        val second = MovieEdition("two", EditionDraft("Extended", 146))
        val latest = Watch("new", LocalDate(2025, 1, 1), "", second.id)
        val older = Watch("old", LocalDate(2024, 1, 1), "", first.id)
        val undated = Watch("unknown", null, "", first.id)
        val movie = Movie("film", "Shore", 2024, null, listOf(undated, older, latest),
            editions = listOf(first, second))
        assertEquals(second.details, movie.listEdition())
        assertNull(movie.copy(watches = listOf(latest.copy(editionId = null), older)).listEdition())
        assertNull(movie.copy(watches = emptyList()).listEdition())
        assertEquals(first.details, movie.copy(watches = emptyList(), editions = listOf(first)).listEdition())
    }

    @Test
    fun platformFiltersUseCanonicalNamesAndPreserveOtherFacets() {
        val game = Game("a", GameDraft("Island", platform = "egs"), emptyList(), listOf(
            GameHolding(StoreGame(GameStore.EPIC, "local", "game:item", "Island"), 1L),
        ))
        assertEquals(listOf("Epic Games"), game.shelfPlatforms())
        val options = listOf(
            ShelfFilter<Game>("Favorite", ShelfFacet.Favorite) { it.details.favorite },
            ShelfFilter<Game>("Steam", ShelfFacet.Platform) { "Steam" in it.shelfPlatforms() },
            ShelfFilter<Game>("Epic Games", ShelfFacet.Platform) { "Epic Games" in it.shelfPlatforms() },
        )
        val browsing = ShelfBrowsing()
        browsing.toggle(1, options)
        browsing.toggle(2, options)
        browsing.toggle(3, options)
        assertEquals(setOf(1, 3), browsing.selected)
    }

    @Test
    fun movieScoreStaysOnThePosterAndListModeKeepsTheFullRating() {
        val dir = Files.createTempDirectory("poster-rating")
        val library = openMediaLibrary(dir.resolve("test.db"))
        try {
            val movie = Movie("coast", "Coast", 2024, 16, emptyList())
            runComposeUiTest {
                var grid by mutableStateOf(true)
                setContent {
                    MomentlyTheme {
                        WithMetadata(library.enrichment, NoDocuments) {
                            Column(Modifier.width(320.dp)) {
                                if (grid) MoviePoster(movie, compact = true, onClick = {}, modifier = Modifier)
                                else MovieListRow(movie, true, 80.dp, {}, Modifier, false) {}
                            }
                        }
                    }
                }
                val inside = hasAnyAncestor(hasTestTag("posterOverlay"))
                onNode(hasText("8.0") and inside, useUnmergedTree = true).assertIsDisplayed()
                onNode(hasText("2024") and inside, useUnmergedTree = true).assertDoesNotExist()
                onNodeWithTag("movieCard").assertTextContains("2024")
                runOnIdle { grid = false }
                onNodeWithTag("posterOverlay", useUnmergedTree = true).assertDoesNotExist()
                onNodeWithTag("movieCard").assertTextContains("8.0 / 10")
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun gamePosterKeepsItsPlatformsTimeAndRatingVisibleWithoutHover() = runComposeUiTest {
        var compact by mutableStateOf(true)
        val caption = ShelfCaption("Steam · Switch · Playing", 18, false, LocalDate(2025, 5, 3),
            year = 2024, useArtwork = false, posterLabel = "20.0h", platforms = listOf("Steam", "Switch"))
        setContent {
            MomentlyTheme {
                CompositionLocalProvider(LocalShellCompact provides compact) {
                    Column(Modifier.width(168.dp)) {
                        ShelfTile(MediaRef(MediaKind.GAME, "test"), "Island", caption, true, Modifier) {}
                    }
                }
            }
        }
        fun assertOverlay() {
            onNodeWithTag("posterOverlay", useUnmergedTree = true).assertExists()
            onNodeWithTag("entry-test").assert(hasContentDescription("Steam · Switch"))
                .assertTextContains("20.0h").assertTextContains("9.0")
            onNodeWithText("/10").assertDoesNotExist()
        }
        assertOverlay()
        onNodeWithText("2024").assertDoesNotExist()
        runOnIdle { compact = false }
        assertOverlay()
        onNodeWithTag("entry-test").assertTextContains("2024").requestFocus()
        assertOverlay()
    }

    @Test
    fun seriesPosterUsesTheActiveSeasonAndNeverInfersAFullSeasonFromSavedEpisodes() {
        fun episode(number: Int) = SeriesEpisode("ep-$number", number, 0, emptyList(), seenWithoutHistory = true)
        val finished = SeriesSeason("first", 1, listOf(episode(1)), expectedEpisodes = 1)
        val current = SeriesSeason("second", 2, (1..6).map(::episode), expectedEpisodes = 8)
        val entry = SeriesEntry("show", SeriesDraft("Lighthouse"), listOf(finished, current))
        assertEquals("S02 · 6/8", entry.posterSeasonProgress())
        assertEquals("S02 · 6/–", entry.copy(seasons = listOf(current.copy(expectedEpisodes = null))).posterSeasonProgress())
        assertNull(entry.copy(seasons = listOf(current.copy(number = 0))).posterSeasonProgress())
        assertNull(entry.copy(seasons = emptyList()).posterSeasonProgress())
    }
}

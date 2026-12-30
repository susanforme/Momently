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
import app.momently.media.*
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
    fun gameWallReflowsFromPlatformMarksToDatedDesktopMetadata() = runComposeUiTest {
        var compact by mutableStateOf(true)
        val caption = ShelfCaption("Steam · Switch · Playing", 18, false, LocalDate(2025, 5, 3),
            year = 2024, useArtwork = false, playTime = "20.0 h", platforms = listOf("Steam", "Switch"))
        setContent {
            MomentlyTheme {
                CompositionLocalProvider(LocalShellCompact provides compact) {
                    Column(Modifier.width(168.dp)) {
                        ShelfTile(MediaRef(MediaKind.GAME, "test"), "Island", caption, true, Modifier) {}
                    }
                }
            }
        }
        onNodeWithTag("entry-test").assert(hasContentDescription("Steam · Switch")).assertTextContains("9.0")
        onNodeWithTag("tileTime-test", useUnmergedTree = true).assertTextEquals("20.0 h")
        onNodeWithText("/10").assertDoesNotExist()
        runOnIdle { compact = false }
        onNodeWithTag("entry-test").assertTextContains("2024").assertTextContains("/10")
        onNodeWithTag("tileTime-test", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithTag("entry-test").requestFocus()
        onNodeWithTag("tileTime-test", useUnmergedTree = true).assertTextEquals("20.0 h")
    }
}

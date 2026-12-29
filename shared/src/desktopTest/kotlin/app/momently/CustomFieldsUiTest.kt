package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class CustomFieldsUiTest {
    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    @Test
    fun validatesCreatesRenamesConfirmsDeletionAndUndoes() {
        val folder = Files.createTempDirectory("momently-fields-ui")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val ref = runBlocking { MediaRef(MediaKind.MOVIE, library.movies.addMovie("Movie", null, null, null)) }
            runComposeUiTest {
                setContent {
                    MomentlyTheme {
                        Column(Modifier.verticalScroll(rememberScrollState())) { CustomFields(ref, library.enrichment) }
                    }
                }
                await("customFields").performClick()
                await("customAdd").performClick()
                await("saveEntry").assertIsNotEnabled()
                onNodeWithTag("customName").performTextReplacement(" Place ")
                onNodeWithTag("customValue").performTextReplacement("Cinema")
                onNodeWithTag("saveEntry").performScrollTo().performClick()
                await("customEdit-0").performScrollTo().performClick()
                await("customName").performTextReplacement("Venue")
                onNodeWithTag("saveEntry").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Venue").fetchSemanticsNodes().size == 1 &&
                    onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty() }
                await("customDelete-0").performClick()
                await("customDeleteCancel").performClick()
                onNodeWithText("Cinema").assertExists()
                onNodeWithTag("customDelete-0").performClick()
                await("customDeleteConfirm").performClick()
                await("customUndo").performScrollTo().performClick()
                await("customEdit-0").assertExists()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("customUndo").fetchSemanticsNodes().isEmpty() }
            }
            assertEquals(listOf(CustomField("Venue", "Cinema")), runBlocking { library.enrichment.customFields(ref).first() })
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}

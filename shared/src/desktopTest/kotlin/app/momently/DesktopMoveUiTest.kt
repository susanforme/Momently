package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.MutableStateFlow

@OptIn(ExperimentalTestApi::class)
class DesktopMoveUiTest {
    private class Plan(path: Path) : DesktopMove {
        override val status = MutableStateFlow(DesktopMoveStatus(path))
        var cancelled = false
        override suspend fun request(target: Path?) {
            cancelled = target == null
            status.value = DesktopMoveStatus(target)
        }
    }

    @Test fun onlyConfirmAcceptsTheReviewedPath() = runComposeUiTest {
        val path = Path.of("Folder with spaces")
        var confirmations = 0
        var cancellations = 0
        setContent {
            MomentlyTheme {
                ConfirmDesktopMove(path, true, { cancellations++ }) { confirmations++ }
            }
        }
        onNodeWithText(path.toString()).assertExists()
        onNodeWithTag("folderDismiss").performClick()
        runOnIdle { assertEquals(0, confirmations); assertEquals(1, cancellations) }
        onNodeWithTag("folderConfirm").performClick()
        runOnIdle { assertEquals(1, confirmations) }
    }

    @Test fun thePendingPathIsHiddenUntilExpandedAndTheMoveCanBeCancelled() {
        val root = Files.createTempDirectory("directory-screen")
        val library = openMediaLibrary(root.resolve("momently.db"))
        try {
            val path = root.resolve("Private destination")
            val plan = Plan(path)
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalDesktopMove provides plan) {
                        MomentlyTheme {
                            Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) {
                                WorkingDirectorySettings(library.backup, true)
                            }
                        }
                    }
                }
                onNodeWithText(path.toString()).assertDoesNotExist()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("folderTotal").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithTag("folderPath").assertDoesNotExist()
                onNodeWithTag("folderDetails").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("folderPath").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText(path.toString()).assertExists()
                onNodeWithTag("folderCheck").assertIsNotEnabled()
                onNodeWithTag("folderCancelMove").performScrollTo().performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("folderCancelMove").fetchSemanticsNodes().isEmpty()
                }
                runOnIdle { assertEquals(true, plan.cancelled) }
                onNodeWithText(path.toString()).assertDoesNotExist()
                onNodeWithTag("folderCheck").assertIsEnabled()
            }
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }
}

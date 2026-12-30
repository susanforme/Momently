package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

@OptIn(ExperimentalTestApi::class)
class GameArchivePersonalTest {
    private fun ComposeUiTest.node(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    private fun ComposeUiTest.save() {
        node("gamePersonalSave").assertIsEnabled().performScrollTo().performClick()
        waitUntil(timeoutMillis = 10000) { onAllNodesWithTag("gamePersonalSave").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun halfPointRatingDatesAndNotesStayIndependentOfStatusAndSessions() {
        val path = Files.createTempDirectory("game-profile")
        val db = openMediaLibrary(path.resolve("profile.db"))
        try {
            val start = LocalDate(2020, 4, 15)
            val id = runBlocking { db.games.saveGame(null, GameDraft("River", startedOn = start)) }
            fun game() = runBlocking { db.games.games.first().single() }
            runDesktopComposeUiTest(1000, 800) {
                setContent {
                    val games by db.games.games.collectAsState(emptyList())
                    games.singleOrNull()?.let { game ->
                        WithMetadata(db.enrichment, NoDocuments) {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                GameArchivePersonal(db.games, game, null)
                            }
                        }
                    }
                }
                node("gamePersonalAdjust").performClick()
                node("gamePersonalInput").performTextReplacement("10.5")
                node("gamePersonalSave").assertIsNotEnabled()
                node("gamePersonalInput").performTextReplacement("0")
                save()
                assertEquals(0, game().details.rating)
                waitUntil(timeoutMillis = 10000) {
                    onAllNodes(hasTestTag("gamePersonalRating") and hasText("0 / 10")).fetchSemanticsNodes().isNotEmpty()
                }
                node("gamePersonalAdjust").performClick()
                node("gamePersonalInput").assertTextContains("0").performTextClearance()
                save()
                assertNull(game().details.rating)
                node("gamePersonalAdjust").performClick()
                node("gamePersonalInput").performTextReplacement("8.5")
                save()
                node("gamePersonalStatus-PAUSED").performClick()
                save()
                node("gamePersonalFinish").performClick()
                node("gamePersonalInput").performTextReplacement("2020-04-14")
                node("gamePersonalSave").assertIsNotEnabled()
                node("gamePersonalInput").performTextReplacement("9999-12-31")
                node("gamePersonalSave").assertIsNotEnabled()
                node("gamePersonalInput").performTextClearance()
                node("cancelEntry").performScrollTo().performClick()
                node("gamePersonalToday").performClick()
                save()
                node("gamePersonalEditNotes").performClick()
                node("gamePersonalInput").performTextReplacement("Side quest")
                val imported = game().details.copy(platform = "Deck", priorMinutes = 80)
                runBlocking { db.games.saveGame(id, imported) }
                save()
                waitUntil(timeoutMillis = 10000) {
                    onAllNodes(hasTestTag("gamePersonalNotes") and hasText("Side quest")).fetchSemanticsNodes().isNotEmpty()
                }
            }
            val persisted = game()
            assertEquals(GameDraft("River", "Deck", status = GameStatus.PAUSED, rating = 17, notes = "Side quest",
                startedOn = start, completedOn = Clock.System.todayIn(TimeZone.currentSystemDefault()), priorMinutes = 80),
                persisted.details)
            assertTrue(persisted.sessions.isEmpty())
        } finally {
            db.close()
            path.toFile().deleteRecursively()
        }
    }

    @Test fun compactImagePreviewIsScopedAndRemovalCanBeCancelledOrUndone() {
        val path = Files.createTempDirectory("game-profile-gallery")
        val db = openMediaLibrary(path.resolve("profile.db"))
        try {
            val bytes = ByteArrayOutputStream().apply {
                ImageIO.write(BufferedImage(32, 18, BufferedImage.TYPE_INT_RGB), "png", this)
            }.toByteArray()
            val game = runBlocking {
                val id = db.games.saveGame(null, GameDraft("River"))
                db.games.games.first().single { it.id == id }
            }
            val (otherShot, shot) = runBlocking {
                val other = db.games.saveGame(null, GameDraft("Forest"))
                db.screenshots.add(ScreenshotDraft(other, "other.png"), bytes) to
                    db.screenshots.add(ScreenshotDraft(game.id, "here.png", description = "North shore"), bytes)
            }
            runDesktopComposeUiTest(390, 844) {
                setContent {
                    CompositionLocalProvider(LocalShellCompact provides true) {
                        WithMetadata(db.enrichment, NoDocuments) {
                            var open by remember { mutableStateOf(false) }
                            var initial by remember { mutableStateOf<Screenshot?>(null) }
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                GameArchivePersonal(db.games, game) { initial = it; open = true }
                            }
                            if (open) ScreenshotGallery(db.screenshots, NoDocuments, game.id, initial) { open = false }
                        }
                    }
                }
                val image = "gamePersonalImage-" + shot.id
                val remove = "gamePersonalRemove-" + shot.id
                node(image).performScrollTo().performClick()
                node("shotDescription").assertTextContains("North shore")
                node("shotBack").performClick()
                node("shotOpen-" + shot.id)
                onNodeWithTag("shotOpen-" + otherShot.id).assertDoesNotExist()
                node("shotBack").performClick()
                node(remove).performScrollTo().performClick()
                node("gamePersonalCancel").performClick()
                assertEquals(2, runBlocking { db.screenshots.list().first().size })
                node(remove).performClick()
                node("gamePersonalConfirm").performClick()
                node("gamePersonalUndo").performScrollTo()
                assertEquals("other.png", runBlocking { db.screenshots.list().first().single().draft.fileName })
                node("gamePersonalUndo").performClick()
                node(image).performScrollTo().assertIsDisplayed()
                assertContentEquals(bytes, runBlocking { db.screenshots.read(shot.id) })
            }
        } finally {
            db.close()
            path.toFile().deleteRecursively()
        }
    }
}

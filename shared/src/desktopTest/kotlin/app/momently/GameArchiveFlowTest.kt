package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalTestApi::class)
class GameArchiveFlowTest {
    @Test
    fun desktopCreatesPlatformAndRestoresItsSession() = exercise(1120, hasOtherGame = false)

    @Test
    fun phoneCanCreateRatherThanLinkAnUnrelatedGame() = exercise(390, hasOtherGame = true)

    @Test
    fun catalogAndPersonalScoresStaySeparateAndUndatedTimeHasNoDatedCharts() {
        val folder = Files.createTempDirectory("momently-archive-scores")
        val db = openMediaLibrary(folder.resolve("library.db"))
        try {
            val id = runBlocking {
                val draft = GameDraft("Valley", "PC", rating = 15, priorMinutes = 90)
                val id = db.games.saveGame(null, draft)
                val candidate = CatalogGame(CatalogIdentity(GameCatalog.IGDB, "1", "valley"), "The Valley",
                    scoreTenths = 96, overview = "Explore the valley. ".repeat(32))
                checkNotNull(db.games.catalog).fill(db.games.games.first().single(), candidate,
                    setOf(GameFact.OVERVIEW, GameFact.SCORE))
                id
            }
            runDesktopComposeUiTest(390, 844) {
                setContent { App(db, NoDocuments) }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                node("categoryGames").performClick()
                node("entry-$id").performClick()
                node("gameExternalScore").assertTextContains("9.6 / 10")
                onNodeWithText("The Valley").assertExists()
                node("gameOverviewToggle").performClick()
                val expandedHeight = node("gameOverview").fetchSemanticsNode().size.height
                node("gameOverviewToggle").performScrollTo().performClick()
                assertTrue(node("gameOverview").fetchSemanticsNode().size.height < expandedHeight)
                node("gameTabPersonal").performScrollTo().performClick()
                node("gamePersonalRating").assertTextContains("7.5 / 10")
                node("gameExternalScore").assertTextContains("9.6 / 10")
                node("gameTabAnalytics").performScrollTo().performClick()
                node("gameAnalysisEmpty")
                node("groupMinutes").assertTextContains("1.5", substring = true)
                onNodeWithTag("gameAnalysisAverage").assertDoesNotExist()
                onNodeWithTag("gameAnalysisCalendar").assertDoesNotExist()
                onNodeWithTag("gameAnalysisTrend").assertDoesNotExist()
            }
        } finally {
            db.close()
            folder.toFile().deleteRecursively()
        }
    }

    private fun exercise(width: Int, hasOtherGame: Boolean) {
        val folder = Files.createTempDirectory("momently-archive")
        val path = folder.resolve("library.db")
        val library = openMediaLibrary(path)
        val date = LocalDate(2024, 2, 29)
        try {
            val base = runBlocking {
                if (hasOtherGame) library.games.saveGame(null, GameDraft("Unrelated", "PS5"))
                library.games.saveGame(null, GameDraft("Hidden Lake", "Steam", priorMinutes = 60))
            }
            fun records() = runBlocking { library.games.games.first() }
            runDesktopComposeUiTest(width, 844) {
                setContent { App(library, NoDocuments) }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun click(tag: String) = node(tag).performScrollTo().performClick()
                fun fill(tag: String, value: String) = node(tag).performScrollTo().performTextReplacement(value)
                fun save() {
                    click("saveEntry")
                    waitUntil(conditionDescription = "Saved", timeoutMillis = 10000) {
                        onAllNodesWithTag("saveEntry").fetchSemanticsNodes().isEmpty()
                    }
                }

                node("categoryGames").performClick()
                node("entry-$base").performClick()
                node("gameTabRecords").assertIsSelected()
                click("gameTabPersonal")
                node("gameArchivePersonal").assertExists()
                click("gameTabAnalytics")
                node("gameAnalysis").assertExists()
                click("gameTabRecords")
                click("gamePlatformAdd")
                if (hasOtherGame) node("gameArchiveCreate").performClick()
                fill("gameArchivePlatform", "Nintendo Switch")
                fill("gameArchiveEdition", "Cartridge")
                save()
                node("gamePlatform-Nintendo Switch").assertTextContains("Cartridge", substring = true)
                val version = records().single { it.details.platform == "Nintendo Switch" }
                assertEquals("Hidden Lake", version.details.title)
                assertEquals("Cartridge", version.details.edition)
                assertTrue(version.sessions.isEmpty())
                assertEquals(GameRelation(base, version.id, GameRelationType.OTHER_PLATFORM),
                    runBlocking { library.games.relations.first().single() })
                onNodeWithTag("gamePlatform-PS5").assertDoesNotExist()

                node("gameLog").performClick()
                click("gameLogTarget-" + version.id)
                fill("gameDay", date.toString())
                fill("gameDuration", "90")
                fill("gameSessionNote", "Found the pier")
                save()
                node("gameSessionEdit")
                val session = records().single { it.id == version.id }.sessions.single()
                assertEquals(90, session.minutes)
                assertEquals(date, session.date)
                assertEquals("Found the pier", session.note)
                assertTrue(records().single { it.id == base }.sessions.isEmpty())
                node("groupMinutes").assertTextContains("2.5", substring = true)

                click("gameSessionRemove-" + session.id)
                node("gameRemoveConfirm").assertIsEnabled()
                assertEquals(session, records().single { it.id == version.id }.sessions.single())
                node("gameRemoveConfirm").performClick()
                node("gameRemoveUndo")
                assertTrue(records().single { it.id == version.id }.sessions.isEmpty())
                node("gameRemoveUndo").performClick()
                waitUntil(conditionDescription = "Session restored", timeoutMillis = 10000) {
                    records().single { it.id == version.id }.sessions.singleOrNull() == session
                }
                node("gameSession-" + session.id).assertExists()
                assertEquals(60L, records().single { it.id == base }.totalMinutes)
                assertEquals(90L, records().single { it.id == version.id }.totalMinutes)
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}

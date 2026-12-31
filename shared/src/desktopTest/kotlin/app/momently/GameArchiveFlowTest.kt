package app.momently

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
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
    fun pendingToolBlocksEscapeNavigationAndClicksThroughBlankSpace() = runDesktopComposeUiTest(1080, 800) {
        val blocked = mutableStateOf(true)
        val open = mutableStateOf(false)
        val navigation = DetailNavigation()
        var shelfClicks = 0
        setContent {
            CompositionLocalProvider(LocalDetailNavigation provides navigation) {
                GameWorkspace {
                    Box(Modifier.fillMaxSize().testTag("shelf").clickable {
                        shelfClicks++
                        open.value = true
                    })
                    if (open.value) GameToolPage({ open.value = false }, blocked.value) {
                        Box(Modifier.fillMaxSize().testTag("tool")) {
                            Box(Modifier.size(48.dp).testTag("toolFocus").clickable {})
                        }
                    }
                }
            }
        }
        onNodeWithTag("shelf").performClick()
        onNodeWithTag("tool").performTouchInput { click() }
        onNodeWithTag("toolFocus").requestFocus().performKeyInput { pressKey(Key.Escape) }
        onNodeWithTag("tool").assertIsDisplayed()
        runOnIdle {
            assertEquals(1, shelfClicks)
            assertTrue(!navigation.enabled)
            blocked.value = false
        }
        onNodeWithTag("toolFocus").performKeyInput { pressKey(Key.Escape) }
        onNodeWithTag("tool").assertDoesNotExist()
        onNodeWithTag("shelf").assertIsDisplayed()
        runOnIdle { assertTrue(navigation.enabled) }
    }

    @Test
    fun desktopToolsPreserveTheRailAndReturnToThePreviousContext() {
        val folder = Files.createTempDirectory("momently-game-tools")
        val db = openMediaLibrary(folder.resolve("library.db"))
        try {
            val game = runBlocking { db.games.saveGame(null, GameDraft("Valley", "PC")) }
            runDesktopComposeUiTest(1280, 900) {
                setContent { App(db, NoDocuments) }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10000) {
                        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun assertPage(tag: String, hidden: String) {
                    val panel = node(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                    val category = node("categoryGames").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                    assertTrue(panel.left >= category.right && panel.top > 0f)
                    onNodeWithTag(hidden).assertDoesNotExist()
                }
                node("categoryGames").performClick()
                node("platformImport").requestFocus().performKeyInput { pressKey(Key.Enter) }
                assertPage("storeSheet", "platformImport")
                node("storeBack").requestFocus().performKeyInput { pressKey(Key.Escape) }
                waitUntil(conditionDescription = "Focus returns to the platform launcher", timeoutMillis = 5000) {
                    onAllNodes(hasTestTag("platformImport") and isFocused()).fetchSemanticsNodes().size == 1
                }
                node("platformImport").assertIsFocused()
                node("entry-$game").performClick()
                node("gameTabPersonal").performScrollTo().performClick()
                node("gamePersonalGallery").performScrollTo().performClick()
                assertPage("shotGallery", "gameDetails")
                node("shotBack").performClick()
                node("gameTabPersonal").assertIsSelected()
                node("librarySettings").performClick()
                node("maintenanceArtwork").performScrollTo()
                    .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
                node("openCoverReview").performScrollTo().performClick()
                assertPage("coverReview", "openCoverReview")
                node("coverClose").performClick()
                node("openCoverReview").assertExists()
            }
        } finally {
            db.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun phoneFitsShortLabelsInOneRowAndGivesLongEditionNamesTheirOwnRows() = runDesktopComposeUiTest(390, 600) {
        val edition = mutableStateOf("Switch")
        setContent {
            CompositionLocalProvider(LocalShellCompact provides true) {
                MomentlyTheme {
                    PlatformTiles("Platform", listOf(
                        PlatformTile("switch", edition.value, "Switch", true),
                        PlatformTile("steam", "Steam", "Steam", false),
                        PlatformTile("epic", "Epic", "Epic Games", false),
                    )) {}
                }
            }
        }
        fun bounds(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        assertEquals(bounds("switch").top, bounds("epic").top)
        runOnIdle { edition.value = "Switch · Anniversary Collector's Edition" }
        waitForIdle()
        assertTrue(bounds("switch").bottom <= bounds("steam").top)
        assertEquals(bounds("switch").height, bounds("steam").height)
    }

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
                val id = library.games.saveGame(null, GameDraft("Hidden Lake", "Steam", priorMinutes = 60))
                val cover = ByteArrayOutputStream()
                ImageIO.write(BufferedImage(20, 30, BufferedImage.TYPE_INT_RGB), "png", cover)
                library.enrichment.setArtwork(MediaRef(MediaKind.GAME, id), inspectArtwork(cover.toByteArray()))
                id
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
                fun noFooter() {
                    for (tag in listOf("metadataOpen", "artworkOpen", "artworkThumbnail", "gameCatalogOpen")) {
                        onNodeWithTag(tag).assertDoesNotExist()
                    }
                }
                node("gameTabRecords").assertIsSelected()
                noFooter()
                val header = hasAnyAncestor(hasTestTag("gameArchiveBar"))
                onNode(hasTestTag("gameLog") and header).assertIsDisplayed().assertHasClickAction()
                onNode(hasTestTag("gameGallery") and header).assertDoesNotExist()
                onNode(hasTestTag("detailSearch") and header).assertDoesNotExist()
                if (width < 840) {
                    onNode(hasTestTag("gameEdit") and header).assertDoesNotExist()
                } else {
                    onNode(hasTestTag("gameEdit") and header).assertIsDisplayed()
                }
                click("gameTabPersonal")
                node("gameArchivePersonal").assertExists()
                node("gameEdit").assertExists()
                noFooter()
                for ((entry, content) in listOf("metadataOpen" to "metadataQuery", "artworkOpen" to "artRole-COVER")) {
                    node("gameMore").performScrollTo().performClick()
                    node(entry).performClick()
                    node(content).assertExists()
                    if (entry == "artworkOpen") node("artworkPreview").assertExists()
                    node("metadataClose").performClick()
                    node("gameTabPersonal").assertIsSelected()
                }
                click("gameTabAnalytics")
                node("gameAnalysis").assertExists()
                noFooter()
                click("gameTabRecords")
                click("gamePlatformAdd")
                if (hasOtherGame) node("gameArchiveLink").assertExists()
                node(if (width < 840) "gameRecordSheet" else "gameRecordDialog").assertIsDisplayed()
                if (width < 840) {
                    onNodeWithTag("gamePlatformChoice-5").assertDoesNotExist()
                    click("gamePlatformExpand")
                    click("gamePlatformChoice-5")
                    node("gameArchivePlatform").assertExists()
                    node("saveEntry").assertIsNotEnabled()
                }
                click("gamePlatformChoice-1")
                node("saveEntry").assertIsNotEnabled()
                click("gamePlatformChoice-0")
                fill("gameArchiveDevice", "OLED")
                click("cancelEntry")
                node("draftKeepEditing").performClick()
                node("gameArchiveDevice").assertTextContains("OLED")
                fill("gameArchiveEdition", "Cartridge")
                click("gameOwnership-SUBSCRIPTION")
                fill("gameArchivePrior", "-1")
                node("saveEntry").assertIsNotEnabled()
                fill("gameArchivePrior", "0.5")
                save()
                node("gamePlatform-Nintendo Switch").assertTextContains("Cartridge", substring = true)
                val version = records().single { it.details.platform == "Nintendo Switch" }
                assertEquals("Hidden Lake", version.details.title)
                assertEquals("Cartridge", version.details.edition)
                assertEquals(GameOwnership.SUBSCRIPTION, version.details.ownership)
                assertEquals("OLED", version.details.device)
                assertEquals(30L, version.totalMinutes)
                assertTrue(version.sessions.isEmpty())
                assertEquals(GameRelation(base, version.id, GameRelationType.OTHER_PLATFORM),
                    runBlocking { library.games.relations.first().single() })
                onNodeWithTag("gamePlatform-PS5").assertDoesNotExist()

                node("gameLog").performClick()
                click("gameLogTarget-" + version.id)
                fill("gameDay", date.toString())
                fill("gameStartTime", "25:00")
                click("gamePreset-90")
                node("saveEntry").assertIsNotEnabled()
                fill("gameStartTime", "20:30")
                node("gameProjectedTotal").assertTextContains("3.0", substring = true)
                fill("gameSessionNote", "Found the pier")
                save()
                node("gameSessionEdit")
                val session = records().single { it.id == version.id }.sessions.single()
                assertEquals(90, session.minutes)
                assertEquals(date, session.date)
                assertEquals(kotlinx.datetime.LocalTime(20, 30), session.startedAt)
                assertEquals("Found the pier", session.note)
                node("gameLastPlayed").assertTextContains("20:30", substring = true)
                assertTrue(records().single { it.id == base }.sessions.isEmpty())
                node("groupMinutes").assertTextContains("3.0", substring = true)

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
                assertEquals(120L, records().single { it.id == version.id }.totalMinutes)
                click("gameTabAnalytics")
                node("gameAnalysisPartial").assertExists()
                node("gameAnalysisAverage").assertTextContains("—")
                val days = node("gameAnalysisDays").fetchSemanticsNode().boundsInRoot
                val average = node("gameAnalysisAverage").fetchSemanticsNode().boundsInRoot
                assertEquals(days.top, average.top)
                assertTrue(days.right < average.left)
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}

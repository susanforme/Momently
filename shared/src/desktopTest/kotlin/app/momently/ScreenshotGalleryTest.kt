package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class ScreenshotGalleryTest {
    private fun image() = ByteArrayOutputStream().apply {
        ImageIO.write(BufferedImage(32, 18, BufferedImage.TYPE_INT_RGB), "png", this)
    }.toByteArray()

    @Test
    fun steamMatchesOnlyUniqueActiveAppIdsAndRecognizesCivilDates() {
        val game = ScreenshotGame("a", "Same title", "PC", "", "42")
        val other = game.copy(id = "b", platform = "Deck", steamAppId = "7")
        val shot = ScreenshotFile("20240229111213_1.jpg", "42") { error("Discovery must not read images") }
        val ordinary = ScreenshotFile("unknown.png") { error("Unexpected read") }
        val suggestion = screenshotChoices(listOf(shot), listOf(game, other), other.id).single()
        assertEquals(game, suggestion.game)
        assertTrue(suggestion.automatic)
        assertEquals("2024-02-29T11:12:13", suggestion.capturedAt)
        assertNull(screenshotTimestamp("20230229111213_1.jpg"))
        assertNull(screenshotTimestamp("20240229111213_Guess.jpg"))
        val ambiguous = listOf(game, other.copy(steamAppId = "42"))
        assertNull(screenshotChoices(listOf(shot), ambiguous, game.id).single().game)
        assertNull(screenshotChoices(listOf(shot), listOf(other), other.id).single().game)
        assertEquals(other, screenshotChoices(listOf(ordinary), listOf(other), other.id).single().game)
    }

    @Test
    fun scansOnlyUserSelectedRootsAndIgnoresSteamThumbnailsAndDuplicates() = runBlocking {
        val root = Files.createTempDirectory("shot-scan").toRealPath()
        try {
            val selected = Files.createDirectories(root.resolve("760/remote/42/screenshots"))
            val bytes = image()
            val original = Files.write(selected.resolve("20220102212459_1.PNG"), bytes)
            Files.write(Files.createDirectory(selected.resolve("thumbnails")).resolve("copy.jpg"), bytes)
            Files.write(selected.resolve("notes.txt"), bytes)
            Files.write(root.resolve("outside.jpg"), bytes)
            val file = desktopScreenshotFiles(listOf(selected, original)).single()
            assertEquals("42", file.steamAppId)
            assertEquals(original.fileName.toString(), file.name)
            assertContentEquals(bytes, file.read())
            assertContentEquals(bytes, Files.readAllBytes(original))
            assertNull(steamScreenshotAppId(Path.of("760/remote/042/screenshots/test.jpg")))
            assertNull(steamScreenshotAppId(Path.of("remote/42/screenshots/test.jpg")))
            assertFailsWith<IllegalArgumentException> { desktopScreenshotFiles(listOf(selected.resolve("../screenshots"))) }
            val alias = try {
                Files.createSymbolicLink(root.resolve("alias"), selected)
            } catch (_: UnsupportedOperationException) {
                null
            } catch (e: java.nio.file.FileSystemException) {
                // Creating a symlink on Windows may require Developer Mode.
                if (java.io.File.separatorChar != '\\') throw e
                null
            }
            if (alias != null) {
                assertFailsWith<IllegalArgumentException> { desktopScreenshotFiles(listOf(alias)) }
                assertFailsWith<IllegalArgumentException> { desktopScreenshotFiles(listOf(alias.resolve(original.fileName))) }
            }
            Unit
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun refusesStaleApplicationsAndChangedFilesBeforeWriting() = runBlocking {
        val root = Files.createTempDirectory("shot-recheck")
        val library = openMediaLibrary(root.resolve("test.db"))
        try {
            library.games.saveGame(null, GameDraft("Sky", "PC"), GamePage.Steam.resolve("42"))
            val games = library.screenshots.games.first()
            val file = ScreenshotFile("sky.png", "42") { image() }
            val row = screenshotChoices(listOf(file), games, null).single()
            assertFailsWith<IllegalArgumentException> {
                saveScreenshotChoice(library.screenshots, row, games, "0".repeat(64))
            }
            assertFailsWith<IllegalArgumentException> {
                saveScreenshotChoice(library.screenshots, row, games + games.single().copy(id = "other"), null)
            }
            assertTrue(library.screenshots.list().first().isEmpty())
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun opensFromStorageAndRequiresConfirmationBeforeImportRemovalAndUndo() {
        val root = Files.createTempDirectory("shot-gallery")
        val library = openMediaLibrary(root.resolve("test.db"))
        val bytes = image()
        val files = object : BackupFiles by NoDocuments, ScreenshotPicker {
            override suspend fun pickScreenshots() = listOf(ScreenshotFile("sky.png", "42") { bytes })
            override val steamFolderPicker: suspend () -> List<ScreenshotFile>? = { pickScreenshots() }
        }
        try {
            val id = runBlocking {
                library.games.saveGame(null, GameDraft("Sky", "PC"), GamePage.Steam.resolve("42"))
            }
            runComposeUiTest {
                val compact = mutableStateOf(false)
                setContent {
                    CompositionLocalProvider(LocalShellCompact provides compact.value) {
                        WithMetadata(library.enrichment, files) { ArtworkSettings(library.enrichment) }
                    }
                }
                fun node(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                node("openShotGallery").performClick()
                node("shotPick").performClick()
                node("shotPreviewTab-2").performClick().assertIsSelected()
                onNodeWithTag("shotInclude").assertDoesNotExist()
                onNodeWithTag("shotImport").assertIsNotEnabled()
                node("shotPreviewTab-1").performClick().assertIsSelected()
                node("shotInclude").assertIsOn()
                node("shotSkip").performClick()
                assertTrue(runBlocking { library.screenshots.list().first().isEmpty() })
                node("shotPick").performClick()
                node("shotImport").performClick()
                node("shotAll")
                runOnIdle { compact.value = true }
                node("shotFilters").performClick()
                node("shotScan").assertIsEnabled()
                node("shotAll").performClick()
                runOnIdle { compact.value = false }
                val shot = runBlocking { library.screenshots.list().first().single() }
                assertEquals(id, shot.draft.gameId)
                assertEquals("PC", shot.draft.platform)
                assertEquals("STEAM", shot.draft.source)
                node("shotRemove").performClick()
                assertEquals(shot, runBlocking { library.screenshots.list().first().single() })
                node("shotConfirm").performClick()
                node("shotUndo").performClick()
                node("shotOpen-${shot.id}").performClick()
                node("shotDescription").performTextInput("caption")
                node("shotSave").performClick()
                node("shotPick")
                runBlocking {
                    assertEquals("caption", library.screenshots.list().first().single().draft.description)
                    assertContentEquals(bytes, library.screenshots.read(shot.id))
                }
            }
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }
}

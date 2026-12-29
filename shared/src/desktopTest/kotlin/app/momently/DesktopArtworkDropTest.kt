package app.momently

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class DesktopArtworkDropTest {
    private fun files(vararg entries: File) = object : Transferable {
        override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
        override fun getTransferData(flavor: DataFlavor): Any {
            require(isDataFlavorSupported(flavor))
            return entries.toList()
        }
    }

    private fun image(folder: Path, width: Int): File {
        val file = folder.resolve("封面 #$width +100%.png").toFile()
        check(ImageIO.write(BufferedImage(width, 10, BufferedImage.TYPE_INT_RGB), "png", file))
        return file
    }

    @Test
    fun nativeFileListHandlesLiteralNamesAndRejectsTextDirectoriesLinksAndOversizedFiles() {
        val dir = Files.createTempDirectory("momently file drop")
        try {
            val source = image(dir, 10)
            val path = droppedPath(files(source))
            assertEquals(source.toPath(), path)
            assertNull(droppedPath(StringSelection(source.toURI().toString())))
            assertNull(droppedPath(StringSelection("https://example.org/file.jpg")))
            assertNull(droppedPath(files()))
            assertNull(droppedPath(files(File("relative.jpg"))))
            assertNull(droppedPath(files(source, source)))
            val huge = Files.write(dir.resolve("huge.png"), ByteArray(MAX_ARTWORK_BYTES + 1))
            runBlocking {
                assertContentEquals(source.readBytes(), readDroppedArtwork(path))
                assertFailsWith<IllegalArgumentException> { readDroppedArtwork(dir) }
                assertFailsWith<IllegalArgumentException> { readDroppedArtwork(huge) }
                if (File.separatorChar == '/') {
                    val link = Files.createSymbolicLink(dir.resolve("link.png"), source.toPath())
                    assertFailsWith<IllegalArgumentException> { readDroppedArtwork(link) }
                }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun previewAndConfirmOnlyForSelectedRoleAndPreserveOriginalOnCancelOrDecodeFailure() {
        val dir = Files.createTempDirectory("momently-drop-preview")
        val library = openMediaLibrary(dir.resolve("movies.db"))
        try {
            val store = library.enrichment
            val ref = runBlocking {
                MediaRef(MediaKind.MOVIE, library.movies.addMovie("Snow", null, null, null))
            }
            val source = image(dir, 20)
            val original = image(dir, 12).readBytes()
            val originalFile = source.readBytes()
            runBlocking { store.setArtwork(ref, inspectArtwork(original), ArtworkRole.BACKDROP) }
            val invalid = Files.write(dir.resolve("invalid.png"), originalFile.copyOf(24)).toFile()
            var next = invalid
            val target = object : ArtworkDropTarget {
                @Composable
                override fun Area(role: String, enabled: Boolean, receive: (suspend () -> ByteArray) -> Unit) {
                    Button({
                        val path = droppedPath(files(next))
                        receive { readDroppedArtwork(path) }
                    }, Modifier.testTag("simulateDrop"), enabled = enabled) { Text(role) }
                }
            }
            val service = object : MetadataService {
                override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate> =
                    error("Unexpected search")
                override suspend fun download(source: ArtworkSource, url: String): Artwork = error("Unexpected download")
            }
            fun bytes(role: ArtworkRole) = runBlocking { store.artwork(ref, role).first()?.bytes }
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalArtworkDropTarget provides target) {
                        MomentlyTheme {
                            MetadataPanel(ref, "Snow", store, service) { error("Unexpected picker") }
                        }
                    }
                }
                fun await(tag: String): SemanticsNodeInteraction {
                    waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                        onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                    return onNodeWithTag(tag)
                }
                fun click(tag: String) = await(tag).performScrollTo().performClick()
                await("artworkOpen").performClick()
                click("artRole-BACKDROP")
                click("simulateDrop")
                await("metadataNotice")
                onNodeWithTag("artworkApply").assertDoesNotExist()
                assertContentEquals(original, bytes(ArtworkRole.BACKDROP))
                runOnIdle { next = source }
                click("simulateDrop")
                click("artworkApply")
                await("metadataQuestion").assertTextContains("Snow", substring = true)
                await("metadataCancel").performClick()
                click("artworkCancelPreview")
                assertContentEquals(original, bytes(ArtworkRole.BACKDROP))
                click("artRole-LOGO")
                click("simulateDrop")
                await("artworkApply")
                await("artworkPreview")
                click("artworkApply")
                await("metadataQuestion").assertTextContains("Snow", substring = true)
                assertNull(bytes(ArtworkRole.LOGO))
                await("metadataConfirm").performClick()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("metadataClose").fetchSemanticsNodes().isEmpty() }
            }
            assertContentEquals(originalFile, bytes(ArtworkRole.LOGO))
            assertContentEquals(original, bytes(ArtworkRole.BACKDROP))
            assertNull(bytes(ArtworkRole.COVER))
            assertContentEquals(originalFile, source.readBytes())
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}

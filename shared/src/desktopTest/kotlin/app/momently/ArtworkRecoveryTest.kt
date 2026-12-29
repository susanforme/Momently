package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import app.momently.resources.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString

@OptIn(ExperimentalTestApi::class)
class ArtworkRecoveryTest {
    private fun image(): Artwork {
        val png = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(12, 8, BufferedImage.TYPE_INT_RGB), "png", png)
        return inspectArtwork(png.toByteArray())
    }

    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    @Test
    fun settingsChecksSameSizeDamageOnlyOnRequestAndKeepsTheTrashedOriginal() {
        val folder = Files.createTempDirectory("momently-check-art")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val ref = runBlocking {
                val film = MediaRef(MediaKind.MOVIE, library.movies.addMovie("Summer", null, null, null))
                library.enrichment.setArtwork(film, image(), ArtworkRole.LOGO)
                library.management.trash(setOf(film))
                film
            }
            val file = folder.resolve("library.db.originals").toFile().listFiles()!!.single()
            val damaged = file.readBytes().also { it[0] = 0 }
            file.writeBytes(damaged)
            val trash = runBlocking { getString(Res.string.manage_trash) }
            val logo = runBlocking { getString(Res.string.art_logo) }
            runComposeUiTest {
                setContent { MomentlyTheme { ArtworkSettings(library.enrichment) } }
                await("refreshArtwork").performClick()
                await("checkOriginals")
                onNodeWithTag("reviewOriginals").assertDoesNotExist()
                onNodeWithTag("checkOriginals").performClick()
                await("unavailableOriginals").performScrollToNode(hasText("Summer"))
                onNodeWithText("Summer").assertTextContains(logo, substring = true)
                    .assertTextContains(trash, substring = true)
                onNodeWithTag("closeOriginals").performClick()
                await("reviewOriginals").assertTextContains("1", substring = true)
            }
            assertContentEquals(damaged, file.readBytes())
            assertEquals(ref, runBlocking { library.enrichment.artworkUsage(true).unavailable.single().ref })
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun missingBackdropRequiresSuccessfulLoadAndConfirmationBeforeReplacing() {
        val folder = Files.createTempDirectory("momently-repair-art")
        val library = openMediaLibrary(folder.resolve("library.db"))
        try {
            val ref = runBlocking {
                val film = MediaRef(MediaKind.MOVIE, library.movies.addMovie("Summer", null, null, null))
                library.enrichment.setArtwork(film, image(), ArtworkRole.BACKDROP)
                film
            }
            Files.delete(folder.resolve("library.db.originals").toFile().listFiles()!!.single().toPath())
            val release = CompletableDeferred<Unit>()
            val store = object : EnrichmentStore by library.enrichment {
                override fun artwork(ref: MediaRef, role: ArtworkRole): Flow<Artwork?> {
                    if (role == ArtworkRole.BACKDROP && !release.isCompleted) return flow {
                        release.await()
                        error("Simulated storage failure")
                    }
                    return library.enrichment.artwork(ref, role)
                }
            }
            val service = object : MetadataService {
                override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate> =
                    error("No search expected")
                override suspend fun download(source: ArtworkSource, url: String): Artwork = error("No download expected")
            }
            val backdrop = runBlocking { getString(Res.string.art_backdrop) }
            val replacement = image()
            runComposeUiTest {
                setContent { MomentlyTheme { MetadataPanel(ref, "Summer", store, service) { replacement } } }
                await("artworkOpen").performClick()
                await("artRole-BACKDROP").performScrollTo().performClick()
                await("artRoleLoading")
                onNodeWithTag("artworkFile").assertDoesNotExist()
                release.complete(Unit)
                await("artRoleRetry")
                onNodeWithTag("artworkFile").assertDoesNotExist()
                onNodeWithTag("artRoleRetry").performScrollTo().performClick()
                await("artworkUnavailable")
                await("artworkFile").performScrollTo().performClick()
                await("artworkApply").performScrollTo().performClick()
                await("metadataQuestion").assertTextContains("Summer", substring = true)
                    .assertTextContains(backdrop, substring = true)
                onNodeWithTag("metadataCancel").performClick()
                assertNull(runBlocking { store.artwork(ref, ArtworkRole.BACKDROP).first()!!.bytes })
                await("artworkApply").performScrollTo().performClick()
                await("metadataConfirm").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("metadataClose").fetchSemanticsNodes().isEmpty()
                }
            }
            runBlocking {
                assertContentEquals(replacement.bytes, store.artwork(ref, ArtworkRole.BACKDROP).first()?.bytes)
                assertNull(store.artwork(ref).first())
                assertTrue(store.artworkUsage(true).unavailable.isEmpty())
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}

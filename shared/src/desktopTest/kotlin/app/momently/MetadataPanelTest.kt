package app.momently

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class MetadataPanelTest {
    private class FixtureService : MetadataService {
        var searches = 0
        var downloads = 0
        val result = MetadataCandidate(
            ProviderId.TVMAZE, "123", "A Show", "Series description", "und",
            "https://www.tvmaze.com/shows/123", "https://static.tvmaze.com/uploads/images/medium_portrait/1/123.png",
        )

        override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate> {
            assertEquals(ProviderId.TVMAZE, provider)
            assertEquals(MediaKind.SERIES, kind)
            assertEquals("Private title", query)
            searches++
            return listOf(result)
        }

        override suspend fun download(source: ArtworkSource, url: String): Artwork {
            downloads++
            val bytes = ByteArrayOutputStream()
            ImageIO.write(BufferedImage(12, 18, BufferedImage.TYPE_INT_RGB), "png", bytes)
            return Artwork(source, url, 12, 18, bytes.toByteArray())
        }
    }

    @Test
    fun searchAndCoverRequireSeparateOptInsAndCacheClearPreservesTheLink() {
        val folder = Files.createTempDirectory("momently-metadata")
        try {
            val library = openMediaLibrary(folder.resolve("library.db"))
            try {
                val service = FixtureService()
                val store = library.enrichment
                val draft = SeriesDraft("Private title", favorite = true, note = "Private note")
                val ref = MediaRef(MediaKind.SERIES, runBlocking { library.series.addSeries(draft) })
                runComposeUiTest {
                    setContent {
                        MomentlyTheme { MetadataPanel(ref, draft.title, store, service) { null } }
                    }

                    fun awaitTag(tag: String) {
                        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                            onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                        }
                    }
                    fun action(tag: String) {
                        awaitTag(tag)
                        onNodeWithTag(tag).performScrollTo().performClick()
                    }

                    awaitTag("metadataOpen")
                    onNodeWithTag("metadataOpen").performClick()
                    onNodeWithTag("metadataQuery").assertExists()
                    assertEquals(0, service.searches)
                    action("metadataSearch")
                    awaitTag("metadataLink-123")
                    assertEquals(1, service.searches)
                    assertTrue(runBlocking { store.links(ref).first().isEmpty() })
                    action("metadataLink-123")
                    awaitTag("metadataUnlink-123")
                    onNodeWithTag("metadataClose").performClick()
                    onNodeWithTag("artworkOpen").performClick()
                    awaitTag("artworkTVmaze")
                    assertEquals(0, service.downloads)
                    action("artworkTVmaze")
                    awaitTag("artworkApply")
                    assertNull(runBlocking { store.artwork(ref).first() })
                    action("artworkApply")
                    awaitTag("artworkThumbnail")
                    onNodeWithTag("artworkOpen").performClick()
                    action("artworkClear")
                    awaitTag("metadataConfirm")
                    assertNotNull(runBlocking { store.artwork(ref).first()?.bytes })
                    onNodeWithTag("metadataConfirm").performClick()
                    awaitTag("metadataNotice")
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("artworkThumbnail").fetchSemanticsNodes().isEmpty()
                    }
                    assertEquals(1, service.downloads)
                    runBlocking {
                        val cover = assertNotNull(store.artwork(ref).first())
                        assertEquals(service.result.imageUrl, cover.url)
                        assertNull(cover.bytes)
                        assertEquals(service.result, store.links(ref).first().single())
                        assertEquals(draft, library.series.entries.first().single().details)
                    }
                }
            } finally {
                library.close()
            }
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}

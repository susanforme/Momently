package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import app.momently.data.*
import app.momently.media.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class BatchCoverReviewTest {
    private class Provider : MetadataService {
        val calls = mutableListOf<ArtworkSource>()
        var before: suspend () -> Unit = {}
        val bytes = ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(16, 24, BufferedImage.TYPE_INT_RGB), "png", this)
        }.toByteArray()

        override suspend fun download(source: ArtworkSource, url: String): Artwork {
            calls.add(source)
            before()
            return inspectArtwork(bytes, source, url).copy(expiresAtMillis = System.currentTimeMillis() + 60_000)
        }

        override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String) =
            error("A local scan must never search by title")
    }

    private fun database(body: suspend MediaLibrary.(Provider, CoverBatch) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("cover-review")
        val library = openMediaLibrary(root.resolve("test.db"))
        try {
            library.body(Provider(), checkNotNull(library.enrichment.coverBatch))
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }

    private suspend fun MediaLibrary.film(id: Int): MediaRef {
        val candidate = MetadataCandidate(ProviderId.TMDB, "$id", "Film $id", "", "en-US",
            "https://www.themoviedb.org/movie/$id", "https://image.tmdb.org/t/p/w342/movie$id.jpg",
            ScreenInfo(complete = true))
        return MediaRef(MediaKind.MOVIE, movies.addMovie(candidate.title, null, null, null, candidate))
    }

    @Test
    fun localScanProtectsExistingCoversAndHandlesMissingLinksAndRights() = database { provider, batch ->
        val manual = film(1)
        enrichment.setArtwork(manual, inspectArtwork(provider.bytes))
        val trashed = film(2)
        management.trash(setOf(trashed))
        games.saveGame(null, GameDraft("Unknown"))
        games.saveGame(null, GameDraft("Steam page"), GamePage.SteamGridDb.resolve("42"))
        games.saveGame(null, GameDraft("Linked"), MetadataCandidate(ProviderId.FREETOGAME, "7", "Linked", "", "en",
            "https://www.freetogame.com/linked", "https://www.freetogame.com/g/7/thumbnail.jpg"))
        val review = CoverReview(batch, provider)
        review.scan()
        assertEquals(4, review.offers.size)
        val locked = review.offers.single { it.ref == manual }
        assertEquals(CoverIssue.Protected, locked.issue)
        assertNull(locked.provider)
        assertFailsWith<IllegalArgumentException> { review.preview(locked) }
        assertEquals(CoverIssue.NotLinked, review.offers.single { it.title == "Unknown" }.issue)
        val grid = review.offers.single { it.title == "Steam page" }
        assertEquals(CoverIssue.Unsupported, grid.issue)
        assertEquals("https://www.steamgriddb.com/game/42", grid.gridPage)
        assertTrue(review.offers.filter { it !== grid }.all { it.gridPage == null })
        assertFailsWith<IllegalArgumentException> { review.preview(grid) }
        assertTrue(review.selected.isEmpty())
        assertTrue(provider.calls.isEmpty())
        val linked = review.offers.single { it.title == "Linked" }
        val image = review.preview(linked)
        assertFailsWith<IllegalArgumentException> { batch.cache(linked, image) }
        assertNull(enrichment.artwork(linked.ref).first())
        batch.cache(linked, image, permission = true)
        assertEquals(ArtworkSource.FREETOGAME, enrichment.artwork(linked.ref).first()?.source)
        assertEquals(ArtworkSource.FILE, enrichment.artwork(manual).first()?.source)
    }

    @Test
    fun transactionRejectsStaleCoverAndTrashChangesArrivingDuringDownload() = database { provider, batch ->
        val first = film(1)
        val second = film(2)
        val rows = batch.scan()
        provider.before = { enrichment.setArtwork(first, inspectArtwork(provider.bytes)) }
        val row = rows.single { it.ref == first }
        val image = batch.preview(row, provider)
        assertFailsWith<CoverChanged> { batch.cache(row, image) }
        provider.before = { management.trash(setOf(second)) }
        val other = rows.single { it.ref == second }
        val next = batch.preview(other, provider)
        assertFailsWith<CoverChanged> { batch.cache(other, next) }
        assertEquals(ArtworkSource.FILE, enrichment.artwork(first).first()?.source)
        assertNull(enrichment.artwork(second).first())
        assertEquals(0L, enrichment.artworkUsage().downloads)
    }

    @Test
    fun refusesCredentialUrlsAndExpiredResponses() = database { provider, batch ->
        val ref = MediaRef(MediaKind.SERIES, series.addSeries(SeriesDraft("Series")))
        val link = MetadataCandidate(ProviderId.TVMAZE, "42", "Series", "", "en",
            "https://www.tvmaze.com/shows/42", "https://static.tvmaze.com/series.jpg")
        enrichment.link(ref, link.copy(imageUrl = "${link.imageUrl}?token=test-only"))
        val invalid = batch.scan().single()
        assertEquals(CoverIssue.Invalid, invalid.issue)
        assertFailsWith<IllegalArgumentException> { batch.preview(invalid, provider) }
        assertTrue(provider.calls.isEmpty())
        enrichment.link(ref, link)
        val row = batch.scan().single()
        val art = batch.preview(row, provider)
        assertFailsWith<ImageCacheDenied> { batch.cache(row, art.copy(expiresAtMillis = 1L)) }
        assertNull(enrichment.artwork(ref).first())
        batch.cache(row, art)
        assertEquals(ArtworkSource.TVMAZE, enrichment.artwork(ref).first()?.source)
    }

    @Test
    fun pauseRetryAndDeselectNeverReplayCompletedCovers() = database { provider, batch ->
        val first = film(1)
        val second = film(2)
        val skipped = film(3)
        val review = CoverReview(batch, provider)
        review.scan()
        review.selected = review.selected.filterTo(mutableSetOf()) { it.ref != skipped }
        provider.before = { review.paused = true }
        review.applySelection()
        assertEquals(listOf(first), review.done.map { it.ref })
        assertEquals(1, provider.calls.size)
        provider.before = { throw ImageCacheDenied() }
        review.applySelection()
        assertEquals(listOf(second), review.failures.keys.map { it.ref })
        provider.before = {}
        review.applySelection(retry = true)
        assertEquals(listOf(first, second), review.done.map { it.ref })
        assertEquals(3, provider.calls.size)
        assertNull(enrichment.artwork(skipped).first())
        assertTrue(review.failures.isEmpty())
        assertTrue(review.selected.isEmpty())
        assertFalse("tmdb.org" in backup.exportJson(includeArtwork = true))
        assertEquals(listOf(skipped), batch.scan().map { it.ref })
        enrichment.clearCache()
        assertEquals(3, batch.scan().size)
    }

    @Test
    fun settingsReviewCanSkipAndConfirmWithoutAutomaticDownloads() = database { provider, _ ->
        val ref = film(5)
        val sources = EntrySources(enrichment, provider, NoDocuments)
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalSources provides sources) {
                    MomentlyTheme { ArtworkSettings(sources.store) }
                }
            }
            fun node(tag: String): SemanticsNodeInteraction {
                waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
                    onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                }
                return onNodeWithTag(tag)
            }
            node("openCoverReview").performClick()
            node("coverClose").assertHasClickAction()
            node("coverScan").assertIsEnabled()
            node("fillCheck-${ref.id}").performClick()
            onNodeWithTag("coverApply").assertIsNotEnabled()
            assertTrue(provider.calls.isEmpty())
            node("fillCheck-${ref.id}").performClick()
            node("coverApply").performClick()
            waitUntil(timeoutMillis = 10_000) {
                onAllNodesWithTag("fillCheck-${ref.id}").fetchSemanticsNodes().isEmpty()
            }
            assertEquals(listOf(ArtworkSource.TMDB), provider.calls)
        }
        assertEquals(ArtworkSource.TMDB, enrichment.artwork(ref).first()?.source)
    }
}

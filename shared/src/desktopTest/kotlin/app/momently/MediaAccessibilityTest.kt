package app.momently

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class MediaAccessibilityTest {
    @Test
    fun gameActionsIdentifyTheEditionEvenWhenNavigatingOnlyButtons() {
        val dir = Files.createTempDirectory("momently-page-labels")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val wiki = MetadataCandidate(ProviderId.WIKIDATA, "Q42", "Island", "", "en", "https://www.wikidata.org/wiki/Q42")
            val game = MediaRef(MediaKind.GAME, runBlocking { library.games.saveGame(null, GameDraft("Game"), wiki) })
            val pages = listOf("1234", "5678").map { requireNotNull(GamePage.Steam.resolve(it)) }
            val service = object : MetadataService {
                override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String) =
                    error("Unexpected title search")
                override suspend fun download(source: ArtworkSource, url: String) = error("Unexpected download")
                override suspend fun wikiFacts(kind: MediaKind, itemId: String, language: String) = WikiFacts(gamePages = pages)
            }
            runComposeUiTest {
                setContent { MomentlyTheme { MetadataPanel(game, "Game", library.enrichment, service) { null } } }
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("metadataOpen").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithTag("metadataOpen").performClick()
                onNodeWithTag("wikiGamePages").performScrollTo().performClick()
                for (page in pages) {
                    val named = hasContentDescription(page.title, substring = true) and hasClickAction()
                    onNodeWithTag("wikiPage-" + page.externalId).assert(named)
                    onAllNodes(named).assertCountEquals(2)
                }
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun largeTextKeepsAlbumActionsAndTheLongConfirmationReachable() {
        val dir = Files.createTempDirectory("momently-album-labels")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val song = runBlocking {
                val id = library.music.addSong(SongDraft("Shore", "River", "Flood"))
                library.music.addRelease(id, "Various artists", "Long compilation ".repeat(14).trim())
                library.music.addRelease(id, "Other artist", "Compilation")
                library.music.songs.first().single()
            }
            runComposeUiTest {
                setContent {
                    MomentlyTheme {
                        CompositionLocalProvider(
                            LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
                            LocalOrganize provides { _: Boolean -> },
                        ) {
                            Column(Modifier.width(310.dp).verticalScroll(rememberScrollState())) {
                                CollectionBar("Music", true, false, true, {}, null, "Add", "addEntry", {})
                                MusicReleases(library.music, song, null) {}
                            }
                        }
                    }
                }
                onNodeWithTag("libraryManage").assertHeightIsAtLeast(48.dp)
                onNodeWithTag("entryList").assertHeightIsAtLeast(48.dp)
                for (release in song.releases) {
                    onNodeWithTag("releaseUnlink-" + release.albumId)
                        .assert(hasContentDescription(release.album, substring = true))
                        .assert(hasContentDescription(release.artist, substring = true))
                }
                val long = song.releases.maxBy { it.album.length }
                onNodeWithTag("releaseUnlink-" + long.albumId).performScrollTo().performClick()
                onNodeWithTag("releasePrompt").assert(hasScrollAction())
                onNodeWithTag("releaseCancel").assertIsDisplayed().performClick()
                onNodeWithTag("releasePrompt").assertDoesNotExist()
            }
            assertEquals(song, runBlocking { library.music.songs.first().single() })
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}

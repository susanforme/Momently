package app.momently

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class UnifiedLinkTest {
    private val address = "https://store.steampowered.com/app/620/Portal_2/?l=tchinese&utm_source=private#about"
    private class Catalog : MetadataService {
        val requests = CopyOnWriteArrayList<String>()
        override suspend fun steamDetails(id: String, language: String): EntrySuggestion {
            requests += id
            return EntrySuggestion(checkNotNull(GamePage.Steam.resolve(id)).copy(title = "Portal 2"),
                facts = WikiFacts(developers = listOf("Valve")))
        }
        override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String) =
            emptyList<MetadataCandidate>().also { requests += "Unexpected keyword" }
        override suspend fun download(source: ArtworkSource, url: String): Artwork = error("Unexpected preview")
    }

    private fun ComposeUiTest.await(tag: String): SemanticsNodeInteraction {
        waitUntil(conditionDescription = tag, timeoutMillis = 10_000) {
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
        return onNodeWithTag(tag)
    }

    private fun checkGame(linked: Boolean = false, offline: Boolean = false, action: ComposeUiTest.(Catalog) -> Unit) {
        val root = Files.createTempDirectory("game-link")
        val db = openMediaLibrary(root.resolve("library.db"))
        try {
            val catalog = Catalog()
            val prefs = AppearanceState(object : AppearanceStore {
                override fun read(key: String): String? = null
                override fun write(key: String, value: String) = Unit
            })
            prefs.data.chooseAutoCovers(false)
            if (offline) prefs.data.select(MediaKind.GAME, emptyList())
            val source = EntrySources(db.enrichment, catalog, NoDocuments)
            if (linked) runBlocking { db.games.saveGame(null, GameDraft("My Portal"), GamePage.Steam.resolve("620")) }
            runDesktopComposeUiTest(1050, 750) {
                setContent {
                    CompositionLocalProvider(LocalSources provides source, LocalAppearance provides prefs) {
                        MomentlyTheme { GameShelf(db.games, db.management, null) }
                    }
                }
                await("addEntry").performClick()
                action(catalog)
            }
            if (!offline) runBlocking {
                val saved = db.games.games.first().single()
                assertEquals(if (linked) "My Portal" else "Portal 2", saved.details.title)
                if (!linked) assertEquals("Valve", saved.details.developer)
                assertEquals(GamePage.Steam.resolve("620"),
                    db.enrichment.links(MediaRef(MediaKind.GAME, saved.id)).first().single())
            }
        } finally {
            db.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test fun pastePreparesDraftWithoutKeywordSearchAndStoresOnlyTheCanonicalPage() = checkGame { catalog ->
        await("addQuery").performTextInput(address)
        await("entrySource")
        assertEquals(listOf("620"), catalog.requests.toList())
        await("saveEntry").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("unifiedAdd").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun existingOwnerIsOfferedInsteadOfAnotherDraft() = checkGame(linked = true) {
        await("addQuery").performTextInput(address)
        await("addResult-620")
        onNodeWithTag("saveEntry").assertDoesNotExist()
    }

    @Test fun localOnlyDoesNotSendLinks() = checkGame(offline = true) { catalog ->
        await("addQuery").performTextInput(address)
        mainClock.advanceTimeBy(1000)
        waitForIdle()
        assertTrue(catalog.requests.isEmpty())
        onNodeWithTag("addManual").assertDoesNotExist()
    }
}

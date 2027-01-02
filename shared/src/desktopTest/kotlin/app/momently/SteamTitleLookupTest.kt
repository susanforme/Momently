package app.momently

import app.momently.data.savedSteamTitles
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking

class SteamTitleLookupTest {
    private val page = checkNotNull(GamePage.Steam.resolve("620"))

    private inner class Catalog : MetadataService {
        var chineseName = "传送门2"
        val calls = mutableListOf<String>()
        var beforeEnglish: suspend () -> Unit = {}
        override suspend fun steamDetails(id: String, language: String): EntrySuggestion {
            assertEquals(page.externalId, id)
            calls += language
            if (language == "en") beforeEnglish()
            return EntrySuggestion(page.copy(title = if (language.startsWith("zh")) chineseName else "Portal 2"))
        }
        override suspend fun wikiGames(page: MetadataCandidate, language: String) =
            fail("Never resolve Steam names through Wikidata")
        override suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String) =
            fail("Do not send local game titles")
        override suspend fun download(source: ArtworkSource, url: String) = fail("Unexpected image request")
    }

    private fun exercise(block: suspend EntrySources.(Catalog) -> Unit) {
        val root = Files.createTempDirectory("steam-locale")
        val library = openMediaLibrary(root.resolve("library.db"))
        try {
            val api = Catalog()
            runBlocking { EntrySources(library.enrichment, api, NoDocuments).block(api) }
        } finally {
            library.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test fun exactAppIdResolvesOnceForSimultaneousRequestsAndBothLanguagesAreSaved() = exercise { api ->
        coroutineScope {
            List(3) { async { steamNames.load("620", "zh") } }.awaitAll().forEach { titles ->
                assertEquals("传送门2", titles.single { it.language == "zh-Hans" }.name)
            }
        }
        assertEquals(setOf("Portal 2", "传送门2"), store.savedSteamTitles("620").map { it.name }.toSet())
        assertEquals("Portal 2", SteamTitleLookup(store, api).load("620", "en").single { it.language == "en" }.name)
        assertEquals(listOf("zh", "en"), api.calls)
    }

    @Test fun preferredNameIsDurableBeforeTheEnglishAliasRequest() = exercise { api ->
        api.beforeEnglish = {
            assertEquals("传送门2", store.savedSteamTitles("620").single().name)
        }
        steamNames.load("620", "zh") { preferred ->
            assertEquals("传送门2", preferred.single().name)
            assertEquals(listOf("zh"), api.calls)
        }
        assertEquals(listOf("zh", "en"), api.calls)
        assertEquals("传送门2", SteamTitleLookup(store, api).load("620", "zh", online = false)
            .single { it.language == "zh-Hans" }.name)
    }

    @Test fun localizedSteamDraftKeepsTheEnglishStoreTitleAndOtherFacts() = exercise { api ->
        val item = EntrySuggestion(page.copy(title = "传送门 2"), facts = WikiFacts(developers = listOf("Valve")))
        val draft = steamNames.localizeSteamDraft(SourceResults(listOf(item)), "zh").matches.single()
        assertEquals("传送门 2", draft.candidate.title)
        assertEquals(listOf("Portal 2"), draft.facts.originalTitles)
        assertEquals(listOf("Valve"), draft.facts.developers)
        assertEquals(listOf("en"), api.calls)
    }

    @Test fun latinOnlySteamLabelDoesNotTriggerWikiFallbackOrRepeatedLookups() = exercise { api ->
        api.chineseName = "Portal 2"
        val source = SourceResults(listOf(EntrySuggestion(page.copy(title = "Portal 2"))))
        assertEquals(source, steamNames.localizeSteamDraft(source, "zh"))
        val saved = store.savedSteamTitles("620")
        assertEquals(setOf("en", "zh-Hans"), saved.map { it.language }.toSet())
        assertTrue(saved.all { it.name == "Portal 2" })
        assertEquals(saved, SteamTitleLookup(store, api).load("620", "zh"))
        assertEquals(listOf("en"), api.calls)
    }

    @Test fun offlineReviewOnlyReadsSavedNames() = exercise { api ->
        assertTrue(steamNames.load("620", "zh", online = false).isEmpty())
        assertTrue(api.calls.isEmpty())
        steamNames.load("620", "en")
        assertEquals("Portal 2", steamNames.load("620", "zh", online = false).single().name)
        assertEquals(listOf("en"), api.calls)
    }
}

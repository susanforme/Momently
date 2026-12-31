package app.momently

import app.momently.data.cachedSteamTitles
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
    private val translated = MetadataCandidate(ProviderId.WIKIDATA, "Q279446", "传送门2", "", "zh-hans",
        "https://www.wikidata.org/wiki/Q279446")

    private inner class Catalog : MetadataService {
        var results = listOf(translated)
        val calls = mutableListOf<String>()
        override suspend fun steamDetails(id: String, language: String): EntrySuggestion {
            assertEquals(page.externalId, id)
            calls += language
            return EntrySuggestion(page.copy(title = "Portal 2"))
        }
        override suspend fun wikiGames(page: MetadataCandidate, language: String): List<MetadataCandidate> {
            assertEquals(this@SteamTitleLookupTest.page, page)
            assertEquals("zh", language)
            calls += "wiki"
            return results
        }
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

    @Test fun exactAppIdResolvesOnceForSimultaneousRequestsAndBothLanguagesAreCached() = exercise { api ->
        coroutineScope {
            List(3) { async { steamNames.load("620", "zh", true) } }.awaitAll().forEach { titles ->
                assertEquals("传送门2", titles.single { it.wikiId == "Q279446" }.name)
            }
        }
        assertEquals(setOf("Portal 2", "传送门2"), store.cachedSteamTitles("620").map { it.name }.toSet())
        assertEquals("Portal 2", steamNames.load("620", "en", false).single().name)
        assertEquals(listOf("zh", "wiki"), api.calls)
    }

    @Test fun localizedSteamDraftKeepsTheEnglishStoreTitleAndOtherFacts() = exercise { api ->
        val item = EntrySuggestion(page.copy(title = "传送门 2"), facts = WikiFacts(developers = listOf("Valve")))
        val draft = steamNames.localizeSteamDraft(SourceResults(listOf(item)), "zh", true).matches.single()
        assertEquals("传送门 2", draft.candidate.title)
        assertEquals(listOf("Portal 2"), draft.facts.originalTitles)
        assertEquals(listOf("Valve"), draft.facts.developers)
        assertEquals(listOf("en"), api.calls)
    }

    @Test fun disabledProviderAmbiguousResultsAndTraditionalOnlyLabelsKeepSteamName() = exercise { api ->
        val source = SourceResults(listOf(EntrySuggestion(page.copy(title = "Portal 2"))))
        assertEquals(source, steamNames.localizeSteamDraft(source, "zh", false))
        assertTrue(api.calls.isEmpty())
        api.results = listOf(translated, translated.copy(externalId = "Q42"))
        assertEquals(source, steamNames.localizeSteamDraft(source, "zh", true))
        api.results = listOf(translated.copy(language = "zh-Hant", title = "傳送門2"))
        assertEquals(source, steamNames.localizeSteamDraft(source, "zh", true))
        assertEquals(listOf("wiki", "wiki"), api.calls)
        assertEquals("Portal 2", store.cachedSteamTitles("620").single().name)
    }
}

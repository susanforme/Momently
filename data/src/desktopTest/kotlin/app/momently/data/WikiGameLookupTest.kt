package app.momently.data

import app.momently.data.providers.MetadataHttp
import app.momently.data.providers.loadWikiGames
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class WikiGameLookupTest {
    private val steam = requireNotNull(GamePage.Steam.resolve("620"))
    private val igdb = requireNotNull(GamePage.Igdb.resolve("portal-2"))

    @Test
    fun verifiesStatementRankExactValueAndReturnedIdentityForBothProperties() = runBlocking {
        for ((page, key) in listOf(steam to "P1733", igdb to "P5794")) {
            fun item(id: String, value: String = page.externalId, rank: String = "normal") =
                """{"type":"item","id":"$id","labels":{"mul":{"value":"Portal 2"},"zh-hans":{"value":"传送门2"}},
                "claims":{"$key":[{"rank":"$rank","mainsnak":{"datatype":"external-id","snaktype":"value",
                "property":"$key","datavalue":{"type":"string","value":"$value"}}}]}}"""
            val http = MetadataHttp { url, params ->
                assertEquals("https://www.wikidata.org/w/api.php", url)
                if (params["action"] == "query") {
                    assertEquals("haswbstatement:$key=" + page.externalId, params["srsearch"])
                    val hits = (1..5).joinToString(",") { """{"ns":0,"title":"Q$it"}""" }
                    """{"query":{"search":[$hits]}}"""
                } else {
                    assertEquals("wbgetentities", params["action"])
                    assertEquals("Q1|Q2|Q3|Q4|Q5", params["ids"])
                    """{"entities":{"Q1":${item("Q1")},"Q2":${item("Q2", page.externalId + "0")},
                    "Q3":${item("Q3", rank = "deprecated")},"Q4":${item("Q44")},"Q5":${item("Q5", rank = "preferred")}}}"""
                }
            }
            val results = loadWikiGames(http, page, "en")
            assertEquals(listOf("Q1", "Q5"), results.map { it.externalId })
            assertEquals("Portal 2", results.first().title)
            assertEquals("传送门2", loadWikiGames(http, page, "zh").first().title)
        }
    }

    @Test
    fun invalidPageNeverRequestsAndAnEmptyResultDiffersFromThrottling() = runBlocking {
        val none = MetadataHttp { _, _ -> error("Unexpected request") }
        assertFailsWith<IllegalArgumentException> { loadWikiGames(none, steam.copy(externalId = "620|123"), "en") }
        assertFailsWith<IllegalArgumentException> { loadWikiGames(none, GamePage.SteamGridDb.resolve("123")!!, "en") }
        val empty = MetadataHttp { _, _ -> """{"query":{"search":[]}}""" }
        assertTrue(loadWikiGames(empty, steam, "en").isEmpty())
        val busy = MetadataHttp { _, _ -> """{"error":{"code":"ratelimited"}}""" }
        assertFailsWith<ProviderBusyException> { loadWikiGames(busy, igdb, "zh") }
        Unit
    }

    @Test
    fun replacingAPageOrLinkingAnotherItemInvalidatesTheReview() = runBlocking {
        val folder = Files.createTempDirectory("wiki-page-check")
        val library = openMediaLibrary(folder.resolve("game.db"))
        try {
            val ref = MediaRef(MediaKind.GAME, library.games.saveGame(null, GameDraft("Local"), steam))
            val candidate = MetadataCandidate(ProviderId.WIKIDATA, "Q279446", "Portal 2", "", "mul",
                "https://www.wikidata.org/wiki/Q279446")
            val other = requireNotNull(GamePage.Steam.resolve("400"))
            with(library.enrichment) {
                link(ref, other)
                assertFailsWith<IllegalStateException> { linkWikiGame(ref, steam, candidate) }
                link(ref, steam)
                linkWikiGame(ref, steam, candidate)
                assertFailsWith<IllegalStateException> { linkWikiGame(ref, steam, candidate) }
                assertEquals(setOf(steam, candidate), links(ref).first().toSet())
            }
        } finally {
            library.close()
            folder.toFile().deleteRecursively()
        }
    }
}

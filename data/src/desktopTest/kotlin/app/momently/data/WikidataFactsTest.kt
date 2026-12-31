package app.momently.data

import app.momently.data.providers.MetadataHttp
import app.momently.data.providers.loadWikiFacts
import app.momently.media.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

class WikidataFactsTest {
    private fun claim(key: String, value: String, rank: String = "normal") =
        """{"rank":"$rank","mainsnak":{"snaktype":"value","property":"$key","datavalue":{"value":$value}}}"""

    @Test
    fun resolvesOnlyRelevantLabelsAndPreciseDatesFromTheRequestedItem() = runBlocking {
        val time = """{"time":"+2020-02-29T00:00:00Z","calendarmodel":"http://www.wikidata.org/entity/Q1985727","before":0,"after":0,"precision":11}"""
        val claims = mapOf(
            "P400" to listOf(claim("P400", """{"id":"Q5"}"""), claim("P400", """{"id":"Q7"}""", "deprecated")),
            "P178" to listOf(claim("P178", """{"id":"Q6"}""")),
            "P57" to listOf(claim("P57", """{"id":"Q8"}""")),
            "P577" to listOf(claim("P577", time), claim("P577", time.replace("2020", "2018").replace(":11", ":9"))),
            "P1733" to listOf(claim("P1733", """"456""""), claim("P1733", """"-1"""")),
            "P5794" to listOf(claim("P5794", """"island-game"""")),
            "P1476" to listOf(claim("P1476", """{"text":"Original"}""")),
        ).entries.joinToString(",") { (key, rows) -> """"$key":[${rows.joinToString(",")}]""" }
        val requests = mutableListOf<String>()
        val http = MetadataHttp { url, params ->
            assertEquals("https://www.wikidata.org/w/api.php", url)
            assertEquals("wbgetentities", params["action"])
            if (params["props"] == "labels") assertEquals("1", params["languagefallback"])
            requests += params.getValue("ids")
            if (params["props"] == "claims") """{"entities":{"Q9":{"id":"Q9","claims":{$claims}}}}"""
            else """{"entities":{
                "Q5":{"id":"Q5","labels":{"zh":{"value":"掌機"},"zh-hans":{"value":"掌机"},"en":{"value":"Portable"}}},
                "Q6":{"id":"Q6","labels":{"en":{"value":"Studio"}}},
                "Q8":{"id":"Q8","labels":{"en":{"value":"Director"}}}
            }}"""
        }
        assertFailsWith<IllegalArgumentException> { loadWikiFacts(http, MediaKind.GAME, "Q9|Q7", "zh") }
        val game = loadWikiFacts(http, MediaKind.GAME, "Q9", "zh")
        assertEquals(listOf("Q9", "Q6|Q5"), requests)
        assertEquals(listOf("掌机"), game.platforms)
        assertEquals(listOf("Studio"), game.developers)
        assertEquals(listOf(LocalDate(2020, 2, 29)), game.dates)
        assertEquals(listOf("456", "island-game"), game.gamePages.map { it.externalId })
        assertTrue(game.directors.isEmpty())
        val film = loadWikiFacts(http, MediaKind.MOVIE, "Q9", "en")
        assertEquals("Q8", requests.last())
        assertTrue(film.gamePages.isEmpty())
        assertEquals(listOf("Director"), film.directors)
        assertEquals(listOf("Original"), film.originalTitles)
    }

    @Test
    fun stalePageLinkReviewCannotReplaceAnUpdatedAssociation() = runBlocking {
        val dir = Files.createTempDirectory("wiki-games")
        val library = openMediaLibrary(dir.resolve("library.db"))
        try {
            val wiki = MetadataCandidate(ProviderId.WIKIDATA, "Q42", "Island", "", "en", "https://www.wikidata.org/wiki/Q42")
            val game = MediaRef(MediaKind.GAME, library.games.saveGame(null, GameDraft("Local"), wiki))
            val first = assertNotNull(GamePage.Steam.resolve("11"))
            val other = assertNotNull(GamePage.Steam.resolve("22"))
            with(library.enrichment) {
                linkGamePage(game, "Q42", null, first)
                assertFailsWith<IllegalStateException> { linkGamePage(game, "Q42", null, other) }
                unlink(game, ProviderId.WIKIDATA)
                assertFailsWith<IllegalStateException> { linkGamePage(game, "Q42", first, other) }
                assertEquals(listOf(first), links(game).first())
            }
        } finally {
            library.close()
            dir.toFile().deleteRecursively()
        }
    }
}

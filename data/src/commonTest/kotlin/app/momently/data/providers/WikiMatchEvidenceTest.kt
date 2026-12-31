package app.momently.data.providers

import app.momently.media.MediaKind
import app.momently.media.ProviderBusyException
import app.momently.media.WikiMatchEvidence
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class WikiMatchEvidenceTest {
    private fun claim(key: String, datatype: String, type: String, value: String, rank: String = "normal") =
        """{"rank":"$rank","mainsnak":{"property":"$key","snaktype":"value","datatype":"$datatype",
            "datavalue":{"value":$value,"type":"$type"}}}"""

    private fun entity(qid: String, kind: String, fields: String = "", rank: String = "normal"): String {
        val type = claim("P31", "wikibase-item", "wikibase-entityid", """{"id":"$kind"}""", rank)
        return """"$qid":{"id":"$qid","type":"item","claims":{"P31":[$type]$fields}}"""
    }

    private fun external(key: String, id: String, rank: String = "normal") =
        claim(key, "external-id", "string", """"$id"""", rank)

    private fun date(key: String, date: String, precision: Int = 11) = claim(key, "time", "time",
        """{"time":"+${date}T00:00:00Z","precision":$precision,"before":0,"after":0,
        "calendarmodel":"http://www.wikidata.org/entity/Q1985727"}""")

    @Test
    fun filtersTypesAndExtractsOnlyTheExpectedExternalIdsAndEarliestYear() = runTest {
        val fields = ""","P4947":[${external("P4947", "157336")},${external("P4947", "9", "deprecated")}],
            "P8600":[${external("P8600", "82")}],
            "P4983":[${external("P4983", "1399")}],
            "P1733":[${external("P1733", "413150")},${external("P1733", "413150")},${external("P1733", "0")},
                     ${external("P1733", "99999999999")},${external("P1733", "../1")},${external("P4983", "1")}]"""
        val dates = ""","P577":[${date("P577", "2016-07-29")},${date("P577", "2014-00-00", 9)},
                  ${date("P577", "1990-02-30")},${date("P577", "1970-00-00", 8)}]"""
        val start = ""","P580":[${date("P580", "2011-04-17")}]"""
        val http = MetadataHttp { _, params ->
            assertEquals("claims", params["props"])
            assertEquals("Q1|Q2|Q3|Q4", params["ids"])
            """{"entities":{${entity("Q1", "Q11424", fields + dates)},${entity("Q2", "Q5398426", fields + start)},
                ${entity("Q3", "Q7889", fields)},${entity("Q4", "Q21191270", fields)},${entity("Q5", "Q7889")}}}"""
        }
        val ids = listOf("Q1", "Q2", "Q3", "Q4", "Q4")
        assertEquals(mapOf("Q1" to WikiMatchEvidence(2014, tmdbIds = listOf("157336"))),
            loadWikiMatchEvidence(http, MediaKind.MOVIE, ids))
        assertEquals(mapOf("Q2" to WikiMatchEvidence(2011, tmdbIds = listOf("1399"), tvMazeIds = listOf("82"))),
            loadWikiMatchEvidence(http, MediaKind.SERIES, ids))
        assertEquals(mapOf("Q3" to WikiMatchEvidence(steamIds = listOf("413150"))),
            loadWikiMatchEvidence(http, MediaKind.GAME, ids))
    }

    @Test
    fun retrievesTheExactTvMazeShowForAWikidataId() = runTest {
        val poster = "https://static.tvmaze.com/uploads/images/medium_portrait/504/1262352.jpg"
        val http = MetadataHttp { url, params ->
            assertTrue(url in setOf("https://api.tvmaze.com/shows/17861", "https://api.tvmaze.com/shows/12"))
            assertTrue(params.isEmpty())
            """{"id":17861,"name":"Dark","summary":"<b>Series</b>","premiered":"2017-12-01","image":{"medium":"$poster"}}"""
        }
        val hit = loadTvMazeDetails(http, "17861")
        assertEquals("17861", hit.externalId)
        assertEquals("Dark", hit.title)
        assertEquals("2017-12-01 · Series", hit.description)
        assertEquals(poster, hit.imageUrl)
        assertFailsWith<IllegalStateException> { loadTvMazeDetails(http, "12") }
        assertFailsWith<IllegalArgumentException> { loadTvMazeDetails(http, "../17861") }
    }

    @Test
    fun splitsOversizedBatchesAndRejectsDeprecatedAndMismatchedEntities() = runTest {
        val ids = (1..12).map { "Q$it" }
        val http = MetadataHttp { _, params ->
            val keys = params.getValue("ids").split('|')
            if (keys.size > 2) throw MetadataResponseTooLarge()
            val rows = keys.joinToString(",") {
                when (it) {
                    "Q1" -> entity(it, "Q11424", rank = "deprecated")
                    "Q2" -> entity(it, "Q11424").replaceFirst(""""id":"Q2"""", """"id":"Q1"""")
                    else -> entity(it, "Q20650540")
                }
            }
            """{"entities":{$rows}}"""
        }
        assertEquals(ids.drop(2), loadWikiMatchEvidence(http, MediaKind.MOVIE, ids).keys.toList())
    }

    @Test
    fun invalidIdsStayOfflineAndPartialFailuresDoNotCreateUniqueMatches() = runTest {
        val http = MetadataHttp { _, _ -> error("Unexpected request") }
        assertTrue(loadWikiMatchEvidence(http, MediaKind.GAME, emptyList()).isEmpty())
        assertFailsWith<IllegalArgumentException> { loadWikiMatchEvidence(http, MediaKind.GAME, listOf("Q1|Q2")) }
        assertFailsWith<IllegalArgumentException> { loadWikiMatchEvidence(http, MediaKind.GAME, List(13) { "Q1" }) }
        assertFailsWith<MetadataResponseTooLarge> {
            loadWikiMatchEvidence({ _, _ -> throw MetadataResponseTooLarge() }, MediaKind.GAME, listOf("Q1"))
        }
        assertFailsWith<ProviderBusyException> {
            loadWikiMatchEvidence({ _, _ -> throw ProviderBusyException() }, MediaKind.GAME, listOf("Q1"))
        }
    }
}

package app.momently.data.providers

import app.momently.media.GameStore
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class EpicPlaytimeTest {
    private val account = "abcdef0123456789".repeat(2)
    private fun game(id: String) = Json.parseToJsonElement(
        """{"namespace":"space","catalogItemId":"item$id","appName":"$id"}"""
    ).jsonObject

    private suspend fun load(times: String) = epicGames(account,
        listOf(game("a"), game("b"), game("c"), game(".."), JsonObject(emptyMap())),
        Json.parseToJsonElement(times).jsonArray,
    ) { namespace, id ->
        assertEquals("space", namespace)
        if (id.endsWith("..")) null else buildJsonObject { put("title", "Game ${id.last()}") }
    }

    @Test fun matchesByArtifactAndKeepsCatalogIdentityAcrossImports() = runTest {
        val batch = load("""[{"artifactId":"c","totalTime":0},{"artifactId":"other","totalTime":70},
                {"artifactId":"a","totalTime":3659.8},{"artifactId":"a","totalTime":60}]""")
        assertEquals(2, batch.skipped)
        assertEquals(listOf(60L, null, 0L), batch.games.map { it.minutes })
        val manifest = parseStoreFile(GameStore.EPIC, account,
            """{"CatalogNamespace":"space","CatalogItemId":"itema","AppName":"a","DisplayName":"Game a"}""")
        assertEquals(manifest.games.single().copy(minutes = 60), batch.games.first())
    }

    @Test fun invalidCountersNeverReplaceAStoredTotalWithZero() = runTest {
        val batch = load("""[{"artifactId":"a","totalTime":-1},{"artifactId":"b","totalTime":9223372036854775807},
            {"artifactId":"c","totalTime":"0"}]""")
        assertEquals(3, batch.games.size)
        assertTrue(batch.games.all { it.minutes == null })
    }

    @Test fun skipsUnrealPrivateAndUnsafeCatalogPathsBeforeFetchingMetadata() = runTest {
        val games = listOf("ue", "..", "foo/bar", "a").map { ns -> buildJsonObject {
            put("namespace", ns)
            put("catalogItemId", "item")
            put("appName", "app")
            if (ns == "a") put("sandboxType", "PRIVATE")
        } }
        val batch = epicGames(account, games, JsonArray(emptyList())) { _, _ -> fail("Unexpected catalog lookup") }
        assertEquals(4, batch.skipped)
        assertTrue(batch.games.isEmpty())
    }
}

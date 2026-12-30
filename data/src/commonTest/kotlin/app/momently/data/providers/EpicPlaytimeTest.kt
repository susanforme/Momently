package app.momently.data.providers

import app.momently.media.GameStore
import kotlin.test.*

class EpicPlaytimeTest {
    private val account = "abcdef0123456789".repeat(2)
    private fun game(id: String) =
        """{"namespace":"space","catalogItemId":"item$id","title":"Game $id","artifactId":"$id"}"""

    @Test fun matchesByArtifactAndKeepsCatalogIdentityAcrossImports() {
        val batch = parseEpicAccount("""{"accountId":"${account.uppercase()}",
            "games":[${game("a")},${game("b")},${game("c")},{}],
            "playtime":[{"artifactId":"c","totalTime":0},{"artifactId":"other","totalTime":70},
                {"artifactId":"a","totalTime":3659},{"artifactId":"a","totalTime":60}]}""")
        assertEquals(1, batch.skipped)
        assertEquals(listOf(60L, null, 0L), batch.games.map { it.minutes })
        val manifest = parseStoreFile(GameStore.EPIC, account,
            """{"CatalogNamespace":"space","CatalogItemId":"itema","AppName":"a","DisplayName":"Game a"}""")
        assertEquals(manifest.games.single().copy(minutes = 60), batch.games.first())
    }

    @Test fun invalidCountersNeverReplaceAStoredTotalWithZero() {
        val batch = parseEpicAccount("""{"accountId":"$account","games":[${game("a")},${game("b")}],
            "playtime":[{"artifactId":"a","totalTime":-1},{"artifactId":"b","totalTime":9223372036854775807}]}""")
        assertEquals(2, batch.games.size)
        assertTrue(batch.games.all { it.minutes == null })
    }

    @Test fun requiresAccountAndCompleteResponses() {
        assertFailsWith<IllegalArgumentException> {
            parseEpicAccount("""{"accountId":"local","games":[],"playtime":[]}""")
        }
        assertFailsWith<IllegalArgumentException> {
            parseEpicAccount("""{"accountId":"$account","games":[],"playtime":null}""")
        }
        assertTrue(parseEpicAccount("""{"accountId":"$account","games":[],"playtime":[]}""").games.isEmpty())
    }
}

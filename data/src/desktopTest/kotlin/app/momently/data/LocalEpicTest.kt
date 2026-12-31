package app.momently.data

import java.io.File
import java.nio.file.Files
import kotlin.test.*

class LocalEpicTest {
    private val player = """{"abc":{"totalUnlocked":1,"playerAchievements":[
        {"playerAchievement":{"sandboxId":"abc","epicAccountId":"owner","achievementName":"A","unlocked":true,
        "progress":1.0,"unlockDate":"2025-01-01T00:00:00.000Z"}},
        {"playerAchievement":{"sandboxId":"abc","epicAccountId":"owner","achievementName":"B","unlocked":false,
        "progress":0.375,"unlockDate":"2025-01-01T00:00:00Z"}}]},"other":null}"""

    private fun folder(block: (File) -> Unit) {
        val root = Files.createTempDirectory("epic-root").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }

    @Test fun heroicCombinesLocalPlayerAndMetadataWithoutLogin() = folder { root ->
        val dir = File(root, "legendaryConfig/legendary")
        File(dir, "metadata").mkdirs()
        File(dir, "achievements.json").writeText(player)
        File(dir, "metadata/game.json").writeText("""{"app_title":"Adventure","metadata":{"id":"item","namespace":"abc"},
            "achievements":{"total_achievements":2,"namespace":"abc","achievements":[
              {"achievement":{"name":"B","lockedDisplayName":"Hidden","hidden":true}},
              {"achievement":{"name":"A","unlockedDisplayName":"Introduction","tier":{"name":"Bronze"},"hidden":false}}
            ]}}""")
        val result = scanLocalEpic(root).single()
        result.validate()
        assertTrue(result.complete)
        assertEquals("abc:item", result.holdingId)
        assertEquals("owner", result.accountId)
        assertEquals("Adventure", result.title)
        assertEquals("Introduction", result.awards[0].name)
        assertEquals("Bronze", result.awards[0].tier)
        assertEquals(1735689600L, result.awards[0].unlockedAt)
        assertTrue(result.awards[1].hidden)
        assertNull(result.awards[1].unlockedAt)
        assertEquals(38L, result.awards[1].progress)
        assertEquals(100L, result.awards[1].target)
    }

    @Test fun launcherItemsProvideOnlyCatalogIdentityAndAmbiguousEditionsStayUnbound() = folder { root ->
        val dir = File(root, "Manifests").apply { mkdirs() }
        val manifest = """{"CatalogNamespace":"abc","CatalogItemId":"base","DisplayName":"Game"}"""
        File(dir, "abc.item").writeText("\uFEFF$manifest")
        assertTrue(scanLocalEpic(root).isEmpty())
        File(root, "achievements.json").writeText(player)
        val result = scanLocalEpic(root).single()
        assertFalse(result.complete)
        assertEquals("abc:base", result.holdingId)
        assertEquals("Game", result.title)
        File(dir, "abcGold.item").writeText(manifest.replace("base","gold"))
        assertNull(scanLocalEpic(root).single().holdingId)
    }

    @Test fun mixedPlayersWrongGamesAndPartialWritesAreRejected() = folder { root ->
        val file = File(root, "achievements.json")
        for (invalid in listOf(player.replaceFirst("owner","other"), player.replaceFirst("abc","other-id"),
                player.dropLast(2), player.replace("\"B\"", "\"A\""), player.replace("owner", ""))) {
            file.writeText(invalid)
            assertTrue(scanLocalEpic(root).isEmpty())
        }
    }
}

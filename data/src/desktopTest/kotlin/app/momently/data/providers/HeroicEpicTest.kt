package app.momently.data.providers

import app.momently.media.GameStore
import app.momently.media.StoreGame
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class HeroicEpicTest {
    private fun profile(block: suspend (Path, Path, Path) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("heroic-profile")
        try {
            val metadata = Files.createDirectories(root.resolve("legendaryConfig/legendary/metadata"))
            val history = Files.createDirectories(root.resolve("store")).resolve("timestamp.json")
            block(root, metadata, history)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun Path.game(app: String, extra: String = "") {
        Files.writeString(resolve("$app.json"), """{"app_name":"$app","app_title":"Lake $app",
            "metadata":{"namespace":"ns","id":"$app","categories":[]$extra}}""")
    }

    @Test fun localHistoryMatchesByAppNotTitleAndDoesNotSumCounters() = profile { root, metadata, history ->
        listOf("app.test", "zero", "missing", "invalid", "literal.name").forEach { metadata.game(it) }
        Files.writeString(history, """{"app":{"test":{"totalPlayed":125.7}},"zero":{"totalPlayed":0},
            "invalid":{"totalPlayed":-1},"unrelated":{"totalPlayed":100},"literal.name":{"totalPlayed":14}}""")
        val batch = readHeroicEpic(root, " alice ")
        val byId = batch.games.associateBy { it.externalId }
        assertEquals(5, byId.size)
        assertEquals(StoreGame(GameStore.EPIC, "alice", "ns:app.test", "Lake app.test", 125), byId["ns:app.test"])
        assertEquals(0L, byId.getValue("ns:zero").minutes)
        assertEquals(14L, byId.getValue("ns:literal.name").minutes)
        assertNull(byId.getValue("ns:missing").minutes)
        assertNull(byId.getValue("ns:invalid").minutes)
        assertEquals(byId, readHeroicEpic(root, "alice").games.associateBy { it.externalId })
    }

    @Test fun unrelatedFilesBrokenRowsAndDlcNeverEnterThePreview() = profile { root, metadata, history ->
        Files.writeString(history, """{"valid":{"totalPlayed":"20"}}""")
        metadata.game("valid")
        metadata.parent.game("user")
        metadata.game("dlc", ""","mainGameItem":{"id":"valid"}""")
        Files.writeString(metadata.resolve("broken.json"), "{")
        Files.writeString(metadata.resolve("wrong.json"), Files.readString(metadata.resolve("valid.json")))
        val batch = readHeroicEpic(root, "")
        assertEquals(3, batch.skipped)
        assertEquals(StoreGame(GameStore.EPIC, "heroic", "ns:valid", "Lake valid"), batch.games.single())
    }

    @Test fun missingOrMalformedHistoryDoesNotBecomeZero() = profile { root, metadata, history ->
        metadata.game("valid")
        assertFailsWith<IllegalArgumentException> { readHeroicEpic(root, "") }
        Files.writeString(history, "[]")
        assertFailsWith<IllegalArgumentException> { readHeroicEpic(root, "") }
    }

    @Test fun linksCannotSelectAnotherProfile() = profile { root, metadata, history ->
        if (System.getProperty("os.name").startsWith("Windows")) return@profile
        metadata.parent.game("outside")
        Files.createSymbolicLink(metadata.resolve("outside.json"), metadata.parent.resolve("outside.json"))
        Files.writeString(history, "{}")
        assertTrue(readHeroicEpic(root, "").games.isEmpty())
        Files.move(history, root.resolve("other.json"))
        Files.createSymbolicLink(history, root.resolve("other.json"))
        assertFailsWith<IllegalArgumentException> { readHeroicEpic(root, "") }
    }
}

package app.momently.data

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalSwitchTest {
    private fun fixture(block: (File) -> Unit) {
        val root = Files.createTempDirectory("local-console").toRealPath().toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }

    private fun daily(date: String, result: String = "ACHIEVED") = """
        {
          "deviceId":"device","date":"$date","result":"$result","playingTime":9999,
          "playedApps":[{"applicationId":"010000000000ABCD","title":"Test"}],
          "anonymousPlayer":{"playedApps":[{"applicationId":"010000000000ABCD","playingTime":600}]},
          "devicePlayers":[
            {"playerId":"a","playedApps":[{"applicationId":"010000000000ABCD","playingTime":3600}]},
            {"playerId":"b","playedApps":[{"applicationId":"010000000000ABCD","playingTime":600}]},
            {"nickname":"Anonymous","playedApps":[{"applicationId":"010000000000ABCD","playingTime":240}]}
          ]
        }
    """.trimIndent()

    @Test fun dailySecondsAreIsolatedAndProvisionalFilesNeverAddTime() = fixture { root ->
        val dir = root.resolve("summaries").apply { mkdir() }
        dir.resolve("pctl-daily-device-2026-03-03.json").writeText(daily("2026-03-03", "UNACHIEVED"))
        dir.resolve("pctl-daily-device-2026-03-02.json").writeText(daily("2026-03-02"))
        dir.resolve("pctl-daily-device-2026-03-04.json").writeText(daily("2026-03-04", "CALCULATING"))
        dir.resolve("pctl-daily-device-2026-03-04-123.json").writeText(daily("2026-03-04"))
        dir.resolve("pctl-daily-other-2026-03-05.json").writeText(daily("2026-03-05"))
        dir.resolve("pctl-daily-device-2026-02-30.json").writeText(daily("2026-02-30"))
        dir.resolve("pctl-daily-device-2026-03-06.json").writeText("{")
        val snapshots = scanLocalSwitch(root)
        assertEquals(2, snapshots.size)
        snapshots.forEach { it.validate() }
        val game = snapshots.single { it.accountId == "device:a" }
        assertEquals("nxapi", game.origin)
        assertEquals(mapOf("2026-03-02" to 60L, "2026-03-03" to 60L), game.days)
        assertNull(game.minutes)
        assertTrue(game.awards.isEmpty())
        assertEquals(20L, snapshots.single { it.accountId == "device:b" }.totalMinutes)
        assertEquals(120L, game.mergePrior(game).totalMinutes)
    }

    @Test fun localEmulatorMetadataReadsOnlyCountersAndKeepsTheSourceExplicit() = fixture { root ->
        fun game(id: String, data: String) {
            val gui = root.resolve("games/$id/gui").apply { mkdirs() }
            gui.resolve("metadata.json").writeText(data)
        }
        game("010000000000abcd", """{"title":"Real","timespan_played":"1.03:04:05.0000000","time_played":600}""")
        game("010000000000bbcd", """{"Title":"Old","time_played":3600}""")
        game("010000000000cccd", """{"title":"Broken","timespan_played":"99:99:99"}""")
        game("0000000000000000", """{"title":"Unknown","time_played":3600}""")
        game("not-a-title", """{"title":"Ignore","time_played":3600}""")
        val snapshots = scanLocalSwitch(root)
        assertEquals(2, snapshots.size)
        assertTrue(snapshots.all { it.origin == "Ryujinx" && it.days.isEmpty() && it.firstPlayedAt == null })
        assertEquals(1, snapshots.map { it.accountId }.distinct().size)
        assertEquals(1624L, snapshots.single { it.externalId == "010000000000ABCD" }.minutes)
        assertEquals(60L, snapshots.single { it.title == "Old" }.minutes)
        assertEquals(snapshots.toSet(), scanLocalSwitch(root.resolve("games")).toSet())
    }
}

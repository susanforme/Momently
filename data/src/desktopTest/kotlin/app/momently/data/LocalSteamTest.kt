package app.momently.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class LocalSteamTest {
    private class Binary : ByteArrayOutputStream() {
        private fun string(value: String) {
            write(value.encodeToByteArray())
            write(0)
        }
        fun number(key: String, value: Int) {
            write(2)
            string(key)
            repeat(4) { write(value ushr (8 * it)) }
        }
        fun label(key: String, value: String) {
            write(1)
            string(key)
            string(value)
        }
        fun section(key: String, block: Binary.() -> Unit) {
            write(0)
            string(key)
            block()
            write(8)
        }
    }

    private fun schema(app: String = "620", extraGroup: Boolean = false, duplicate: Boolean = false, title: String? = null) = Binary().apply {
        section(app) {
            if (title != null) label("gamename", title)
            section("stats") {
                section("42") {
                    section("bits") {
                        section("31") {
                            label("name", "BLINK")
                            section("display") {
                                section("name") {
                                    label("token", "DO_NOT_USE")
                                    label("schinese", "眨眼")
                                    label("english", "Blink")
                                }
                                label("icon", "blink.jpg")
                                label("icon_gray", "blink_bw.jpg")
                                section("desc") { label("english", "Look away.") }
                            }
                        }
                        section("1") {
                            label("name", if (duplicate) "BLINK" else "STEPS")
                            section("display") { number("hidden", 1) }
                            section("progress") {
                                label("min_val", "10")
                                label("max_val", "110.00000")
                                section("value") {
                                    label("operation", "statvalue")
                                    label("operand1", "stepsTaken")
                                }
                            }
                        }
                    }
                }
                section("11") {
                    label("name", "StepsTaken")
                    number("type", 1)
                }
                if (extraGroup) section("43") {
                    section("bits") { section("0") { label("name", "UNKNOWN") } }
                }
            }
        }
        write(8)
    }.toByteArray()

    private fun stats(account: Int, mask: Int = Int.MIN_VALUE, steps: Int = 47) = Binary().apply {
        number("accountid", account)
        section("cache") {
            section("42") {
                number("data", mask)
                section("AchievementTimes") {
                    number("31", 1_700_000_000)
                    number("1", 0)
                }
            }
            section("11") { number("data", steps) }
        }
    }.toByteArray()

    private fun installation(block: (File, File) -> Unit) {
        val home = Files.createTempDirectory("steam-test").toFile()
        try {
            val dir = home.resolve("appcache/stats").apply { mkdirs() }
            dir.resolve("UserGameStatsSchema_620.bin").writeBytes(schema())
            dir.resolve("UserGameStats_12_620.bin").writeBytes(stats(12))
            home.resolve("userdata/12").mkdirs()
            block(home, dir)
        } finally { home.deleteRecursively() }
    }

    @Test fun readsLocalSteamFilesAndResolvesAccountTitleLanguageAndBit31() = installation { home, dir ->
        home.resolve("steamapps").mkdirs()
        home.resolve("steamapps/appmanifest_620.acf").writeText(
            "\"AppState\"\r\n{\r\n\t\"appid\"\t\"620\"\r\n\t\"name\" \"Portal 2\"\r\n}",
        )
        val row = scanLocalSteam(home, "zh-Hans").single()
        row.validate()
        assertEquals(PlatformSource.STEAM, row.platform)
        assertEquals("76561197960265740", row.accountId)
        assertEquals("620", row.holdingId)
        assertEquals("620", row.externalId)
        assertEquals("Portal 2", row.title)
        assertTrue(row.complete)
        assertEquals(
            PlatformAward("BLINK", "眨眼", true, 1_700_000_000, "Look away."),
            row.awards.single { it.code == "BLINK" },
        )
        assertEquals(
            PlatformAward("STEPS", "STEPS", false, hidden = true, progress = 37, target = 100),
            row.awards.single { it.code == "STEPS" },
        )
        assertEquals("Blink", scanLocalSteam(dir, "en").single().awards.first().name)
        assertContentEquals(stats(12), dir.resolve("UserGameStats_12_620.bin").readBytes())
    }

    @Test fun ignoresUnrelatedProfilesAndNeverTreatsAStaleTimeAsAnUnlock() = installation { home, dir ->
        dir.resolve("UserGameStats_14_620.bin").writeBytes(stats(14, mask = 2))
        assertEquals(1, scanLocalSteam(home).size)
        home.resolve("userdata/14").mkdirs()
        val rows = scanLocalSteam(home)
        assertEquals(2, rows.size)
        val other = rows.single { it.accountId == "76561197960265742" }
        assertEquals("Steam #620", other.title)
        assertTrue(other.awards.single { it.code == "STEPS" }.unlocked)
        assertFalse(other.awards.single { it.code == "BLINK" }.unlocked)
        assertTrue(other.awards.all { it.unlockedAt == null && it.progress == null })
    }

    @Test fun incompleteDataOmitsUnavailableGroupsAndProgressDoesNotGrantUnlocks() = installation { home, dir ->
        dir.resolve("UserGameStatsSchema_620.bin").writeBytes(schema(extraGroup = true))
        dir.resolve("UserGameStats_12_620.bin").writeBytes(stats(12, steps = 999))
        val row = scanLocalSteam(home).single()
        assertFalse(row.complete)
        assertEquals(2, row.awards.size)
        val steps = row.awards.single { it.code == "STEPS" }
        assertEquals(100L, steps.progress)
        assertFalse(steps.unlocked)
    }

    @Test fun rejectsMismatchedIdentitiesTruncationAndDuplicateCodes() = installation { home, dir ->
        val player = dir.resolve("UserGameStats_12_620.bin")
        player.writeBytes(stats(15))
        assertTrue(scanLocalSteam(home).isEmpty())
        player.writeBytes(stats(12).dropLast(1).toByteArray())
        assertTrue(scanLocalSteam(home).isEmpty())
        player.writeBytes(stats(12))
        val source = dir.resolve("UserGameStatsSchema_620.bin")
        for (bad in listOf(schema("621"), schema(duplicate = true), schema().dropLast(2).toByteArray(),
            byteArrayOf(100, 0, 8), ByteArray(100))) {
            source.writeBytes(bad)
            assertTrue(scanLocalSteam(home).isEmpty())
        }
    }

    @Test fun damagedFilesDoNotHideValidGamesAndWrongManifestIsIgnored() = installation { home, dir ->
        home.resolve("steamapps").mkdirs()
        home.resolve("steamapps/appmanifest_620.acf").writeText("\"appid\" \"999\"\n\"name\" \"Wrong\"")
        dir.resolve("UserGameStatsSchema_620.bin").writeBytes(schema(title = "Schema title"))
        dir.resolve("UserGameStats_12_555.bin").writeBytes(stats(12))
        dir.resolve("UserGameStatsSchema_555.bin").writeBytes(byteArrayOf(8))
        val rows = scanLocalSteam(home)
        assertEquals("Schema title", rows.single().title)
    }

    @Test fun readsSchemaAndImageWithoutAPlayerFileAndRejectsInvalidBytesAndForeignUrls() = installation { home, dir ->
        dir.resolve("UserGameStats_12_620.bin").delete()
        val files = DesktopSteamIconFiles(home)
        val urls = files.definitions("620").getValue("BLINK")
        val url = "https://shared.steamstatic.com/community_assets/images/apps/620/blink.jpg"
        assertEquals(url, urls.unlocked)
        assertEquals(url.replace("blink.jpg", "blink_bw.jpg"), urls.locked)
        val icon = dir.resolve("620/blink.jpg").apply { parentFile.mkdirs() }
        icon.writeText("invalid")
        assertNull(files.readIcon("620", url))
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_RGB),
            "jpg", icon)
        assertContentEquals(icon.readBytes(), files.readIcon("620", url))
        assertFailsWith<IllegalArgumentException> { files.readIcon("400", url) }
        assertTrue(files.definitions("400").isEmpty())
        assertTrue(DesktopSteamIconFiles(dir).definitions("620").isNotEmpty())
    }
}

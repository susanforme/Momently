package app.momently.data

import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlin.test.*

class LocalPs3Test {
    private val config = """<?xml version="1.0" encoding="utf-8"?>
        <trophyconf version="1.1">
        <npcommid>NPWR12345_00</npcommid>
        <title-name>Example &amp; Test</title-name>
        <group id="001"><name>Extra</name></group>
        <trophy id="007" hidden="yes" ttype="G" gid="001"><name>Hidden</name><detail>Secret</detail></trophy>
        <trophy id="000" hidden="no" ttype="P"><name><![CDATA[Final award]]></name><detail>Earn all trophies</detail></trophy>
        </trophyconf>""".trimIndent()

    private fun userData() = ByteBuffer.allocate(112 + 2 * 96 + 2 * 112).apply {
        putInt(0, 0x818F54AD.toInt())
        putInt(8, 2)
        putInt(48, 4)
        putInt(52, 80)
        putInt(60, 2)
        putLong(64, 112L)
        putInt(80, 6)
        putInt(84, 96)
        putInt(92, 2)
        putLong(96, 304L)
        repeat(2) { i ->
            val pos = 304 + i * 112
            putInt(pos, 6)
            putInt(pos + 4, 96)
            putInt(pos + 8, i)
            putInt(pos + 16, i * 7)
            putInt(pos + 20, 1 - i)
            putLong(pos + 40, 63_871_286_400_000_000L)
        }
    }

    private fun folder(check: (File, File) -> Unit) {
        val root = Files.createTempDirectory("ps3-awards").toFile()
        try {
            val set = File(root, "dev_hdd0/home/00000001/trophy/NPWR12345_00")
            set.mkdirs()
            File(set,"TROPCONF.SFM").writeText(config)
            File(set,"TROPUSR.DAT").writeBytes(userData().array())
            check(root, set)
        } finally { root.deleteRecursively() }
    }

    @Test fun directReaderJoinsByIdAndIsolatesProfilesAndInstalls() = folder { root, set ->
        val row = scanLocalPs3(root).single()
        row.validate()
        assertEquals("RPCS3", row.origin)
        assertEquals(PlatformSource.PSN, row.platform)
        assertEquals("NPWR12345_00", row.externalId)
        assertEquals("Example & Test", row.title)
        assertTrue(row.complete)
        assertTrue(row.accountId.endsWith("-00000001"))
        assertFalse(row.accountId.contains(root.name))
        assertEquals(row, scanLocalPs3(set.parentFile).single())
        assertEquals(listOf("0","7"), row.awards.map { it.code })
        val (first, second) = row.awards
        assertEquals("Final award", first.name)
        assertEquals("Earn all trophies", first.description)
        assertEquals("Platinum", first.tier)
        assertEquals(1735689600L, first.unlockedAt)
        assertTrue(first.unlocked)
        assertEquals("Gold", second.tier)
        assertTrue(second.hidden)
        assertFalse(second.unlocked)
        assertNull(second.unlockedAt)
        set.copyRecursively(File(root, "dev_hdd0/home/00000002/trophy/NPWR12345_00"))
        assertEquals(2, scanLocalPs3(root).map { it.accountId }.distinct().size)
        folder { other, _ -> assertNotEquals(row.accountId, scanLocalPs3(other).single().accountId) }
    }

    @Test fun rejectsExternalEntitiesMalformedXmlAndMixedTrophySets() = folder { root, set ->
        val xml = File(set, "TROPCONF.SFM")
        for (invalid in listOf(
            config.replace("<trophyconf ", """<!DOCTYPE trophyconf [<!ENTITY leak SYSTEM "file:///never-read">]><trophyconf """)
                .replace("Hidden", "&leak;"),
            config.replace("NPWR12345_00","NPWR12345_01"),
            config.replace("007","000"),
            config.dropLast(1),
        )) {
            xml.writeText(invalid)
            assertTrue(scanLocalPs3(root).isEmpty())
        }
    }

    @Test fun rejectsTruncationInvalidStatesAndOffsetsWithoutFabricatingDates() = folder { root, set ->
        val dat = File(set, "TROPUSR.DAT")
        for (invalid in listOf(
            userData().array().copyOf(510),
            userData().putInt(0, 5).array(),
            userData().putLong(96, Long.MAX_VALUE).array(),
            userData().putInt(324, 2).array(),
            userData().putInt(432, 0).array(),
        )) {
            dat.writeBytes(invalid)
            assertTrue(scanLocalPs3(root).isEmpty())
        }
        dat.writeBytes(userData().putLong(344, 0).array())
        val first = scanLocalPs3(root).single().awards.first()
        assertTrue(first.unlocked)
        assertNull(first.unlockedAt)
    }
}

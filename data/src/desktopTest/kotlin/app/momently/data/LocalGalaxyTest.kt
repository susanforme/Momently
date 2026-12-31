package app.momently.data

import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.sql.Statement
import kotlin.test.*

class LocalGalaxyTest {
    private fun catalog(block: (File, Statement) -> Unit) {
        val root = Files.createTempDirectory("galaxy local #").toFile()
        try {
            val main = File(root, "storage/galaxy-2.0.db")
            main.parentFile.mkdirs()
            DriverManager.getConnection("jdbc:sqlite:${main.toPath().toUri().toASCIIString()}").use { db ->
                db.createStatement().use { sql ->
                    sql.execute("PRAGMA journal_mode=WAL")
                    sql.execute("CREATE TABLE UserAchievements(gameReleaseKey TEXT,userId INTEGER,apikey TEXT,unlockTime TEXT,isUnlocked INTEGER)")
                    block(root, sql)
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun activeWalReadsOnlyMatchingAccountsAndReleasesWithoutWriting() = catalog { root, sql ->
        sql.execute("CREATE TABLE GamePieces(releaseKey,gamePieceTypeId,value,userId)")
        sql.execute("CREATE TABLE GamePieceTypes(id,type)")
        sql.execute("INSERT INTO GamePieceTypes VALUES(9,'title')")
        sql.execute("""INSERT INTO GamePieces VALUES ('gog_123',9,'{"title":"Portal"}',NULL),
            ('gog_123',9,'"Mine"',202),('psn_NPWR1',9,'Other',NULL)""")
        sql.execute("CREATE TABLE LocalizedAchievements(gameReleaseKey,apikey,name,description,languageId)")
        sql.execute("INSERT INTO LocalizedAchievements VALUES('gog_123','A','Welcome','Enter',1)")
        sql.execute("CREATE TABLE LibraryReleases(releaseKey,userId)")
        sql.execute("""INSERT INTO LibraryReleases VALUES ('gog_123',101),('gog_123',202),('psn_NPWR1',101),('epic_title',101)""")
        sql.execute("""INSERT INTO UserAchievements VALUES ('gog_123',101,'A','2025-01-01 00:00:00',1),
            ('gog_123',202,'A','2025-01-01T00:00:00Z',0),('gog_123',303,'A','2025-01-02',1),
            ('psn_NPWR1',101,'gold',NULL,1),('epic_title',101,'B','1735689600',1),('unknown',101,'C',NULL,1)""")
        fun version() = sql.executeQuery("PRAGMA data_version").use { it.next(); it.getInt(1) }
        val before = version()
        val rows = scanLocalGalaxy(PlatformSource.GOG, root).associateBy { it.accountId }
        rows.values.forEach { it.validate() }
        assertEquals(setOf("101", "202"), rows.keys)
        val first = rows.getValue("101")
        assertEquals("Portal", first.title)
        assertFalse(first.complete)
        assertEquals("Welcome", first.awards.single().name)
        assertEquals(1735689600L, first.awards.single().unlockedAt)
        assertEquals("Mine", rows.getValue("202").title)
        assertNull(rows.getValue("202").awards.single().unlockedAt)
        assertTrue(rows.getValue("202").awards.single().hidden)
        assertEquals("psn_NPWR1", scanLocalGalaxy(PlatformSource.PSN, root).single().externalId)
        assertEquals(1735689600L, scanLocalGalaxy(PlatformSource.EPIC, root).single().awards.single().unlockedAt)
        assertEquals(before, version())
    }

    @Test fun gameRuntimeFillsNamesWithoutReversingLibraryUnlocks() = catalog { root, sql ->
        sql.execute("CREATE TABLE ProductAuthorizations(clientId,productId)")
        sql.execute("INSERT INTO ProductAuthorizations VALUES('5678','9012')")
        sql.execute("INSERT INTO UserAchievements VALUES ('gog_9012',123,'A',NULL,1)")
        val gameplay = File(root, "Applications/5678/Gameplay/123/gameplay.db")
        gameplay.parentFile.mkdirs()
        DriverManager.getConnection("jdbc:sqlite:${gameplay.toPath().toUri().toASCIIString()}").use { db ->
            db.createStatement().use { s ->
                s.execute("CREATE TABLE database_info(key,value)")
                s.execute("INSERT INTO database_info VALUES('achievements_retrieved',0)")
                s.execute("CREATE TABLE achievement(key,name,description,visible_while_locked,unlock_time)")
                s.execute("""INSERT INTO achievement VALUES('A','Found','Item',1,NULL),
                    ('B','End','Spoiler',0,NULL),('C','Start','New',1,'2025-01-01T01:00:00+01:00')""")
                assertEquals("A", scanLocalGalaxy(PlatformSource.GOG, root).single().awards.single().name)
                s.execute("UPDATE database_info SET value=1")
            }
        }
        val result = scanLocalGalaxy(PlatformSource.GOG, root).single()
        result.validate()
        assertTrue(result.complete)
        assertEquals("Found", result.awards[0].name)
        assertTrue(result.awards[0].unlocked)
        assertTrue(result.awards[1].hidden)
        assertFalse(result.awards[1].unlocked)
        assertEquals(1735689600L, result.awards[2].unlockedAt)
    }

    @Test fun missingOptionalColumnsKeepUnlocksAndSharedTitles() = catalog { root, sql ->
        sql.execute("CREATE TABLE Products(id INTEGER)")
        sql.execute("CREATE TABLE GamePieceTypes(id,type)")
        sql.execute("CREATE TABLE GamePieces(releaseKey,gamePieceTypeId,value)")
        sql.execute("CREATE TABLE LocalizedAchievements(gameReleaseKey,apikey)")
        sql.execute("INSERT INTO GamePieceTypes VALUES(9,'title')")
        sql.execute("INSERT INTO GamePieces VALUES('gog_55',9,'Title')")
        sql.execute("INSERT INTO UserAchievements VALUES('gog_55',55,'FIRST',NULL,1)")
        val snapshot = scanLocalGalaxy(PlatformSource.GOG, root).single()
        assertEquals("Title", snapshot.title)
        assertTrue(snapshot.awards.single().unlocked)
    }

    @Test fun missingOrInvalidDatabasesAreNotCreatedOrChanged() {
        val root = Files.createTempDirectory("galaxy-missing").toFile()
        try {
            val file = File(root, "galaxy-2.0.db")
            assertTrue(scanLocalGalaxy(PlatformSource.GOG, root).isEmpty())
            assertFalse(file.exists())
            file.writeText("unsupported")
            assertTrue(scanLocalGalaxy(PlatformSource.GOG, root).isEmpty())
            assertEquals("unsupported", file.readText())
        } finally { root.deleteRecursively() }
    }
}

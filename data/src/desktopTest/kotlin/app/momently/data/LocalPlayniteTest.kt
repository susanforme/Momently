package app.momently.data

import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalPlayniteTest {
    private fun fixture(current: Boolean = true, run: (File, File) -> Unit) {
        val root = Files.createTempDirectory("playnite data ").toRealPath().toFile()
        try {
            val db = root.resolve("ExtensionsData/e6aad2c9-6e06-4d8d-ac55-ac3b252b5f7b/achievement_cache.db")
            check(db.parentFile.mkdirs())
            val defs = if (current) "PlatformDefinitions" else "AchievementDefinitions"
            DriverManager.getConnection("jdbc:sqlite:${db.toPath().toUri().toASCIIString()}").use { connection ->
                connection.createStatement().use { sql ->
                    sql.execute("CREATE TABLE Users(Id, CreatedUtc, ExternalUserId, ProviderKey, IsCurrentUser, FriendSource)")
                    sql.execute("CREATE TABLE Games(Id, ProviderKey, ProviderGameKey, ProviderGameId, PlayniteGameId, GameName)")
                    sql.execute("CREATE TABLE UserGameProgress(Id,UserId,GameId,TotalAchievements,AchievementsUnlocked)")
                    sql.execute("CREATE TABLE $defs(Id,GameId,ApiName,DisplayName,Description,Hidden,TrophyType)")
                    sql.execute("CREATE TABLE UserAchievements(UserGameProgressId,AchievementDefinitionId,Unlocked,UnlockTimeUtc,ProgressNum,ProgressDenom)")
                    if (current) sql.execute("CREATE VIEW AchievementDefinitions AS SELECT * FROM PlatformDefinitions WHERE 0")
                    sql.execute("""
                        INSERT INTO Users VALUES
                        (1,'2024-05-06T11:12:13Z','unmapped','PSN',1,NULL),
                        (2,'','friend','PSN',0,'friends'),
                        (3,'','epic-owner','Epic',1,NULL),
                        (4,'','gog-owner','GOG',1,NULL)
                    """)
                    sql.execute("""
                        INSERT INTO Games VALUES
                        (11,'PSN','NPWR001_00',NULL,'id-ps4','Same'),
                        (12,'PSN','NPWR002_00',NULL,'id-ps5','Same'),
                        (13,'Epic',NULL,NULL,'id-epic','Elsewhere'),
                        (14,'GOG',NULL,142,'id-gog','Galaxy')
                    """)
                    sql.execute("""
                        INSERT INTO UserGameProgress VALUES
                        (21,1,11,2,1),(22,2,11,2,2),(23,1,12,1,0),(24,3,13,1,1),(25,4,14,7,1)
                    """)
                    sql.execute("""
                        INSERT INTO $defs VALUES
                        (31,11,'1','First','About',0,'platinum'),(32,11,'2','Secret','Hidden',1,'silver'),
                        (33,12,'1','First','About',0,'bronze'),(34,13,'win','Win','',0,NULL),(35,14,'go','Go','',0,NULL)
                    """)
                    sql.execute("""
                        INSERT INTO UserAchievements VALUES
                        (21,31,1,'2025-04-01T02:00:00.0000000Z',NULL,NULL),
                        (21,32,0,'2025-02-01T00:00:00Z',3,6),(22,32,1,NULL,NULL,NULL),
                        (23,33,0,NULL,NULL,NULL),(24,34,1,NULL,NULL,NULL),(25,35,1,NULL,NULL,NULL),
                        (21,33,1,NULL,NULL,NULL)
                    """)
                }
            }
            run(root, db)
        } finally { root.deleteRecursively() }
    }

    @Test fun readsOnlyTheOwnerAndKeepsTrophySetsIndependent() = fixture { root, db ->
        val original = db.readBytes()
        val sets = scanLocalPlaynite(PlatformSource.PSN, root)
        sets.forEach { it.validate() }
        assertEquals(2, sets.size)
        assertEquals(1, sets.map { it.accountId }.distinct().size)
        assertTrue(sets.all { it.accountId.startsWith("Playnite-local:") && it.complete })
        val ps4 = sets.single { it.externalId == "NPWR001_00" }
        assertEquals(2, ps4.awards.size)
        assertEquals("platinum", ps4.awards.first().tier)
        assertEquals(Instant.parse("2025-04-01T02:00:00Z").epochSecond, ps4.awards.first().unlockedAt)
        val hidden = ps4.awards.last()
        assertTrue(hidden.hidden)
        assertFalse(hidden.unlocked)
        assertNull(hidden.unlockedAt)
        assertEquals(3L, hidden.progress)
        assertEquals(6L, hidden.target)
        assertFalse(sets.single { it.externalId == "NPWR002_00" }.awards.single().unlocked)
        assertTrue(original.contentEquals(db.readBytes()))
    }

    @Test fun readsCommittedWalRowsWithoutWritingOrCheckpointingTheSource() = fixture { root, file ->
        DriverManager.getConnection("jdbc:sqlite:${file.toPath().toUri().toASCIIString()}").use { writer ->
            writer.createStatement().use { sql ->
                sql.execute("PRAGMA journal_mode=WAL")
                sql.execute("PRAGMA wal_autocheckpoint=0")
                sql.execute("UPDATE Games SET GameName='Committed' WHERE Id=11")
                writer.autoCommit = false
                sql.execute("UPDATE Games SET GameName='Not committed' WHERE Id=11")
                val wal = File(file.path + "-wal")
                val database = file.readBytes()
                val frames = wal.readBytes()
                assertTrue(frames.isNotEmpty())
                val read = scanLocalPlaynite(PlatformSource.PSN, root)
                assertEquals("Committed", read.single { it.externalId == "NPWR001_00" }.title)
                assertTrue(database.contentEquals(file.readBytes()))
                assertTrue(frames.contentEquals(wal.readBytes()))
                writer.rollback()
            }
        }
    }

    @Test fun filteredEpicAndGogUseProviderSpecificIdentitiesAndPreservePartialCounts() = fixture(false) { _, db ->
        val epic = scanLocalPlaynite(PlatformSource.EPIC, db.parentFile).single()
        assertEquals("epic-owner", epic.accountId)
        assertEquals("local:id-epic", epic.externalId)
        assertTrue(epic.complete)
        val gog = scanLocalPlaynite(PlatformSource.GOG, db.parentFile).single()
        assertEquals("142", gog.externalId)
        assertFalse(gog.complete)
        assertTrue(scanLocalPlaynite(PlatformSource.SWITCH, db.parentFile).isEmpty())
    }
}

package app.momently.data.vault

import app.momently.data.SqlLibraryBackup
import app.momently.data.openMediaLibrary
import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import okio.Path.Companion.toPath
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class JournalVaultTest {
    private fun devices(test: suspend (MediaLibrary, MediaLibrary, Path) -> Unit) = runBlocking {
        val folder = Files.createTempDirectory("journal-devices")
        val windows = openMediaLibrary(folder.resolve("windows.db"))
        val android = openMediaLibrary(folder.resolve("android.db"))
        try { test(windows, android, folder.resolve("shared")) } finally {
            windows.close()
            android.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun rollingArchivesFollowTheConfirmedLocalPlanAcrossRestarts() = devices { pc, _, root ->
        var clock = 1_000L
        val counts = mutableListOf<Int>()
        val secure = object : ScheduleKey {
            override suspend fun getOrCreate(id: String) = "device-only-schedule-secret"
            override suspend fun delete(id: String) = Unit
        }
        fun reopen() = JournalVault(pc.backup as SqlLibraryBackup, VaultHome(root.toString(), secure,
            saveRolling = { _, settings, count ->
                assertTrue(settings.encrypted)
                assertFalse(settings.artwork)
                counts += count
            })) { clock }
        val config = VaultSettings(password = "private test passphrase", artwork = false)
        pc.movies.addMovie("Field", null, null, null)
        reopen().scheduleLocal(config, 1, 3)
        reopen().runIfDue()
        reopen().updateLocalSchedule(reopen().status(), 1, 7)
        assertEquals(listOf(3), counts)
        clock += 3_600_000L
        reopen().runIfDue()
        assertEquals(listOf(3, 7), counts)
        reopen().schedule(VaultSettings(), 0)
        clock += 3_600_000L
        reopen().runIfDue()
        assertEquals(listOf(3, 7), counts)
    }

    private val MediaLibrary.vault get() = checkNotNull(backup.vault)
    private suspend fun MediaLibrary.publish(settings: VaultSettings) {
        val review = vault.sync(settings)
        assertTrue(review.conflicts.isEmpty())
        review.confirm(emptySet())
    }

    @Test fun concurrentOfflineEditsConvergeAfterRefreshingStalePreview() = devices { pc, phone, dir ->
        val config = VaultSettings(location = dir.toString(), password = "Shared password!")
        val id = pc.movies.addMovie("Unseen title", null, null, null)
        val draft = pc.vault.sync(config)
        assertFalse(Files.exists(dir))
        draft.confirm(emptySet())
        phone.publish(config)
        pc.movies.setRating(id, 19)
        phone.movies.addWatch(id, WatchDraft(null, "On the train"))
        val stale = phone.vault.sync(config)
        pc.publish(config)
        assertFailsWith<VaultChanged> { stale.confirm(emptySet()) }
        val refreshed = phone.vault.sync(config)
        assertTrue(refreshed.changes.any { it.incoming && it.field == "rating" })
        assertTrue(refreshed.changes.any { !it.incoming && it.field == "movieWatches" })
        assertTrue(refreshed.conflicts.isEmpty())
        refreshed.confirm(emptySet())
        pc.publish(config)
        for (library in listOf(pc, phone)) {
            val movie = library.movies.entries.first().single()
            assertEquals(19, movie.rating)
            assertEquals("On the train", movie.watches.single().note)
            assertTrue(library.vault.sync(config).changes.isEmpty())
        }
        assertTrue(pc.vault.history(config).isEmpty())
        assertFalse(dir.toFile().walkTopDown().filter { it.isFile }.any { it.readText().contains("Unseen title") })
    }

    @Test fun choosePerFieldSkipRejectStaleLocalAndMergeTagsAndTrash() = devices { pc, phone, dir ->
        val config = VaultSettings(location = dir.toString(), encrypted = false)
        val id = pc.movies.addMovie("Film", null, 10, null)
        val refs = setOf(MediaRef(MediaKind.MOVIE, id))
        pc.publish(config)
        phone.publish(config)
        pc.movies.setRating(id, 16)
        pc.movies.editMovie(id, "Home", null)
        phone.movies.setRating(id, 18)
        phone.movies.editMovie(id, "Travel", null)
        pc.management.addTag(refs, "A")
        phone.management.addTag(refs, "B")
        pc.publish(config)
        val skipped = phone.vault.sync(config)
        assertEquals(setOf("rating", "title"), skipped.conflicts.map { it.field }.toSet())
        assertEquals(18, phone.movies.entries.first().single().rating)
        phone.movies.setFavorite(id, true)
        assertFailsWith<VaultChanged> { skipped.confirm(emptySet()) }
        val preview = phone.vault.sync(config)
        preview.confirm(setOf(preview.conflicts.single { it.field == "title" }.key))
        pc.publish(config)
        for (library in listOf(pc, phone)) {
            val movie = library.movies.entries.first().single()
            assertEquals("Home", movie.title)
            assertEquals(18, movie.rating)
            assertTrue(movie.favorite)
            assertTrue(library.backup.exportJson().contains("\"tag\":\"A\""))
            assertTrue(library.backup.exportJson().contains("\"tag\":\"B\""))
        }
        pc.management.trash(refs)
        pc.publish(config)
        phone.publish(config)
        assertTrue(phone.movies.entries.first().isEmpty())
        phone.management.restore(refs)
        phone.publish(config)
        pc.publish(config)
        assertEquals(18, pc.movies.entries.first().single().rating)
    }

    @Test fun historyRestoresPriorStateAndRejectsCorruptObjectsOrDowngrade() = devices { pc, phone, dir ->
        val config = VaultSettings(location = dir.toString(), password = "mypassphrase")
        val id = pc.movies.addMovie("Version one", null, null, null)
        val first = pc.vault.backup(config)
        assertEquals(0, pc.vault.backup(config).changedBlocks)
        pc.movies.setRating(id, 17)
        val second = pc.vault.backup(config)
        assertEquals(listOf(second, first), phone.vault.history(config))
        assertFailsWith<VaultLocked> { phone.vault.backup(VaultSettings(location = dir.toString(), encrypted = false)) }
        assertFailsWith<VaultLocked> { phone.vault.history(VaultSettings(location = dir.toString(), password = "wrong password")) }
        phone.vault.restore(config, first).confirm()
        assertNull(phone.movies.entries.first().single().rating)
        dir.resolve("momently-v1/objects").toFile().listFiles()!!.forEach { it.writeText("bad") }
        assertFailsWith<IllegalStateException> { phone.vault.restore(config, second) }
    }

    @Test fun selectivelyRecoverPersonalFieldsOnAllMediaWithoutRollingBackNewActivity() = devices { pc, _, dir ->
        val config = VaultSettings(location = dir.toString(), encrypted = false, artwork = true)
        val film = pc.movies.addMovie("Same", null, 17, null, details = MovieInfo(review = "First review"))
        val show = pc.series.addSeries(SeriesDraft("Same", favorite = true))
        val game = pc.games.saveGame(null, GameDraft("Same", notes = "Old game note", customTitle = "Old label"))
        val song = pc.music.addSong(SongDraft("Same", "Artist", note = "Old song note"))
        val version = pc.vault.backup(config)
        pc.movies.setRating(film, 19)
        pc.movies.editMovie(film, "Retitled", null, MovieInfo(genres = "New"))
        pc.series.editSeries(show, SeriesDraft("Same", rating = 10))
        pc.games.saveGame(game, GameDraft("Same", platform = "PC"))
        pc.music.editSong(song, SongDraft("Same", "Artist", genre = "Pop"))
        val stale = pc.vault.recover(config, version)
        assertEquals(setOf(MediaKind.MOVIE, MediaKind.SERIES, MediaKind.GAME, MediaKind.MUSIC),
            stale.fields.map { it.kind }.toSet())
        assertEquals("8.5", stale.fields.single { it.kind == MediaKind.MOVIE && it.field == "rating" }.remote)
        assertFailsWith<IllegalArgumentException> { stale.confirm(setOf("forged")) }
        assertFailsWith<IllegalArgumentException> { stale.confirm(emptySet()) }
        pc.movies.addWatch(film, WatchDraft(null, "Recent"))
        assertFailsWith<VaultChanged> { stale.confirm(setOf(stale.fields.first().key)) }
        val fresh = pc.vault.recover(config, version)
        fresh.confirm(fresh.fields.filter { it.field != "rating" }.map { it.key }.toSet())
        val movie = pc.movies.entries.first().single()
        assertEquals("Retitled", movie.title)
        assertEquals("Recent", movie.watches.single().note)
        assertEquals(19, movie.rating)
        assertEquals(MovieInfo(genres = "New", review = "First review"), movie.details)
        assertEquals(SeriesDraft("Same", 10, true), pc.series.entries.first().single().details)
        assertEquals(GameDraft("Same", platform = "PC", notes = "Old game note", customTitle = "Old label"),
            pc.games.games.first().single().details)
        assertEquals("Old song note", pc.music.songs.first().single().details.note)
        assertEquals("Pop", pc.music.songs.first().single().details.genre)
        val ratings = pc.vault.recover(config, version)
        assertEquals(2, ratings.fields.size)
        ratings.confirm(ratings.fields.map { it.key }.toSet())
        assertEquals(17, pc.movies.entries.first().single().rating)
        assertNull(pc.series.entries.first().single().details.rating)
        assertTrue(pc.vault.recover(config, version).fields.isEmpty())
        assertEquals(listOf(version), pc.vault.history(config))
        assertFalse(Files.exists(dir.resolve("momently-v1/sync")))
    }

    @Test fun incrementalWritesReuseUnchangedBlocksAndReadBeforeHeadAfterInterruption() = devices { _, _, dir ->
        val storage = LocalStore(dir.toString().toPath(), null)
        val settings = VaultSettings(encrypted = false)
        suspend fun open() = Versions.open(storage, settings, "head")
        val prefix = """{"data":"${"a".repeat(900_000)}","next":"""
        val first = open().publish(prefix + "1}", false)
        val second = open().publish(prefix + "2}", false)
        assertTrue(first.changedBlocks > second.changedBlocks)
        assertEquals(1, second.changedBlocks)
        assertFailsWith<IllegalStateException> { open().publish(prefix + "3}", false) { error("cancel before CAS") } }
        assertEquals(second.id, open().current)
        assertEquals(prefix + "2}", open().read(second.id))
    }

    @Test fun savedTargetBindsReviewToTheConfirmedScheduleAcrossRestarts() = devices { pc, phone, dir ->
        val secure = object : ScheduleKey {
            override suspend fun getOrCreate(id: String) = "device-only-passphrase"
            override suspend fun delete(id: String) = Unit
        }
        val root = dir.resolve("state")
        fun reopen() = JournalVault(pc.backup as SqlLibraryBackup, VaultHome(root.toString(), secure))
        val config = VaultSettings(location = "private", password = "private test passphrase")
        val sync = root.resolve("backups/private/momently-v1/sync")
        pc.movies.addMovie("Film", null, 18, null)
        assertFailsWith<VaultChanged> { reopen().savedDestination() }
        reopen().schedule(config, 1)
        val first = reopen().savedDestination()
        assertEquals(VaultTarget.LOCAL, first.target)
        assertEquals("private", first.location)
        assertTrue(first.encrypted)
        assertFalse(first.toString().contains(config.password))
        val old = reopen().syncSaved(first)
        assertFalse(Files.exists(sync))
        reopen().schedule(config, 6)
        assertFailsWith<VaultChanged> { reopen().syncSaved(first) }
        assertFailsWith<VaultChanged> { old.confirm(emptySet()) }
        assertFalse(Files.exists(sync))
        val second = reopen().savedDestination()
        reopen().syncSaved(second).confirm(emptySet())
        phone.publish(VaultSettings(location = sync.parent.parent.toString(), password = config.password))
        assertEquals(18, phone.movies.entries.first().single().rating)
        val pending = reopen().syncSaved(second)
        reopen().schedule(config, 0)
        assertFailsWith<VaultChanged> { pending.confirm(emptySet()) }
        assertFailsWith<VaultChanged> { reopen().syncSaved(second) }
    }

    @Test fun localScheduleFollowsConfirmedPolicyWithoutUnlockingOrPruning() = devices { pc, _, root ->
        var clock = 1_800_000_000_000L
        var locked = false
        var reads = 0
        val secure = object : ScheduleKey {
            override suspend fun getOrCreate(id: String): String {
                reads++
                if (locked) throw VaultUnavailable()
                return "device-only-schedule-secret"
            }
            override suspend fun delete(id: String) = Unit
        }
        fun reopen() = JournalVault(pc.backup as SqlLibraryBackup, VaultHome(root.toString(), secure)) { clock }
        val config = VaultSettings(location = "personal", password = "private test passphrase")
        suspend fun editor() = reopen().openRetention(config, reopen().history(config))
        assertFailsWith<IllegalArgumentException> { reopen().scheduleLocal(config, 24, 5) }
        assertFailsWith<IllegalArgumentException> { reopen().scheduleLocal(config, 48, 3) }
        assertFailsWith<IllegalArgumentException> { reopen().scheduleLocal(VaultSettings(encrypted = false), 24, 3) }
        assertFailsWith<IllegalArgumentException> { reopen().scheduleLocal(VaultSettings(VaultTarget.GITHUB), 24, 3) }
        assertEquals(0, reads)

        val first = reopen().backup(config)
        val pins = setOf(first.id)
        editor().preview(10, pins).save()
        pc.movies.addMovie("New", null, null, null)
        reopen().scheduleLocal(config, 24, 7)
        val initial = reopen().status()
        assertEquals(7, initial.keepRecent)
        assertEquals(7, editor().keepRecent)
        assertEquals(pins, editor().pinned)
        val history = reopen().history(config)
        assertEquals(2, history.size)
        reopen().watchDestination(reopen().savedDestination())
        assertEquals(initial, reopen().status())

        editor().preview(10, pins).save()
        reopen().updateLocalSchedule(reopen().status(), 6, 10)
        assertEquals(10, reopen().status().keepRecent)
        assertEquals(6, reopen().status().hours)
        editor().preview(14, pins).save()
        val before = reads
        locked = true
        val advanced = reopen().status()
        assertEquals(14, advanced.keepRecent)
        assertFailsWith<VaultChanged> { reopen().updateLocalSchedule(initial, 168, 3) }
        assertFailsWith<VaultChanged> { reopen().scheduleLocal(config, 24, 7) }
        assertEquals(before, reads)
        assertFailsWith<VaultUnavailable> { reopen().updateLocalSchedule(advanced, 168, 3) }
        assertEquals(advanced, reopen().status())
        locked = false

        reopen().updateLocalSchedule(advanced, 168, 3)
        val weekly = reopen().status()
        assertEquals(168, weekly.hours)
        assertEquals(3, weekly.keepRecent)
        assertEquals(initial.lastMillis, weekly.lastMillis)
        assertTrue(reopen().watchStatus().enabled)
        reopen().updateLocalSchedule(weekly, 720, 30)
        assertEquals(720, reopen().status().hours)
        assertEquals(30, editor().keepRecent)
        assertEquals(pins, editor().pinned)
        assertEquals(history, reopen().history(config))
        pc.movies.addMovie("Next", null, null, null)
        clock += 720 * 3_600_000L - 1
        reopen().runIfDue()
        assertEquals(history, reopen().history(config))
        clock++
        reopen().runIfDue()
        assertEquals(30, reopen().status().keepRecent)
        assertEquals(clock, reopen().status().lastMillis)
        assertEquals(history, reopen().history(config).drop(1))
        reopen().schedule(config, 720)
        val generic = reopen().status()
        assertNull(generic.keepRecent)
        assertFailsWith<VaultChanged> { reopen().updateLocalSchedule(generic, 24, 3) }
        assertFailsWith<VaultChanged> { reopen().scheduleLocal(config, 24, 3) }
        assertEquals(30, editor().keepRecent)
        assertEquals(generic, reopen().status())
    }

    @Test fun scheduledBackupRunsOncePerIntervalAndStoresNoPlaintextSecrets() = devices { pc, phone, dir ->
        var clock = 1_800_000_000_000L
        val secure = object : ScheduleKey {
            var deleted = false
            override suspend fun getOrCreate(id: String) = "device-only-schedule-secret"
            override suspend fun delete(id: String) { deleted = true }
        }
        val root = dir.resolve("private")
        fun restart() = JournalVault(pc.backup as SqlLibraryBackup, VaultHome(root.toString(), secure)) { clock }
        val config = VaultSettings(password = "sensitive passphrase")
        restart().schedule(config, 1)
        assertFalse(Files.readString(root.resolve("device/schedule")).contains(config.password))
        pc.movies.addMovie("New", null, null, null)
        restart().runIfDue()
        assertEquals(1, restart().history(config).size)
        clock += 3_600_000
        restart().runIfDue()
        assertEquals(2, restart().history(config).size)
        assertFalse(Files.exists(root.resolve("backups/default/momently-v1/sync")))
        assertTrue(phone.movies.entries.first().isEmpty())
        restart().schedule(config, 0)
        assertTrue(secure.deleted)
        assertEquals(0, restart().status().hours)
    }
}

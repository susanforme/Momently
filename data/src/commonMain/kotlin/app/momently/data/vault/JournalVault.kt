package app.momently.data.vault

import app.momently.data.SqlLibraryBackup
import app.momently.media.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

// A single process can have a foreground library and a background worker open together.
// Other devices use conditional writes at the destination, never this mutex.
private val gate = Mutex()

@Serializable
private class Plan(
    val target: VaultTarget, val location: String, val username: String, val token: String,
    val encrypted: Boolean, val password: String, val artwork: Boolean, val hours: Int,
) {
    fun settings() = VaultSettings(target, location, username, token, encrypted, password, artwork)
}

@Serializable
private class Schedule(
    val hours: Int, val sealed: String, val last: Long?, val failure: Long?,
    val watch: PointerWatch = PointerWatch(),
) {
    fun withWatch(value: PointerWatch) = Schedule(hours, sealed, last, failure, value)
}

private class SavedDestination(plan: Plan, val sealed: String) :
    VaultDestination(plan.target, plan.location.trim(), plan.encrypted)

internal class JournalVault(
    private val library: SqlLibraryBackup,
    private val home: VaultHome,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : BackupVault, OriginalExchange, VaultRetention, DeviceWatch {
    override val absoluteDirectories get() = home.lock != null

    private suspend fun <T> exclusive(block: suspend () -> T) =
        withContext(Dispatchers.IO) { gate.withLock { block() } }

    private suspend fun open(settings: VaultSettings, stream: String = "head") =
        Versions.open(home.connect(settings), settings, stream)

    private suspend fun takeSnapshot(settings: VaultSettings): VaultVersion {
        val snapshot = library.exportVersion(settings.artwork)
        return open(settings).publish(snapshot, settings.artwork)
    }

    override suspend fun backup(settings: VaultSettings) = exclusive { takeSnapshot(settings) }

    override suspend fun history(settings: VaultSettings) = exclusive { open(settings).history(settings.historyLimit()) }

    internal suspend fun verifyRecovery(
        settings: VaultSettings, version: VaultVersion, expectedHead: String,
        verify: suspend (String) -> BackupSummary,
    ): BackupSummary = exclusive {
        if (!settings.encrypted) throw VaultLocked()
        val versions = Versions.open(RetentionSource(home.connect(settings)), settings, "head")
        if (versions.current != expectedHead) throw VaultChanged()
        val selection = versions.history(settings.historyLimit()).firstOrNull { it.id == version.id }
        if (selection == null || selection.millis != version.millis || selection.artwork != version.artwork) {
            throw VaultChanged()
        }
        val document = versions.read(version.id)
        versions.verify()
        val summary = verify(document)
        versions.verify()
        summary
    }

    override suspend fun localArchives() = exclusive { home.localArchives() }

    override suspend fun openRetention(settings: VaultSettings, history: List<VaultVersion>): RetentionEditor {
        val page = history.toList()
        return exclusive {
            val versions = Versions.open(RetentionSource(home.connect(settings)), settings, "head")
            if (page.isEmpty() || versions.current != page.first().id) throw VaultChanged()
            val path = retentionPath(settings, versions.namespace)
            val previous = home.state.read(path)
            val policy = RetentionPolicy.read(previous)
            RetentionEditor(policy.keepRecent, policy.pins.toSet()) { count, pins ->
                val selection = RetentionPolicy(1, count, pins.sorted())
                exclusive {
                    if (!previous.contentEquals(home.state.read(path))) throw VaultChanged()
                    val report = versions.previewRetention(selection.keepRecent, selection.pins.toSet())
                    if (report.take(page.size).map { it.version } != page) throw VaultChanged()
                    suspend fun archive(): RetentionArchive = exclusive {
                        suspend fun checkSource() {
                            if (!previous.contentEquals(home.state.read(path))) throw VaultChanged()
                            versions.verify()
                        }
                        checkSource()
                        home.createArchive { destination ->
                            val count = versions.archiveTo(
                                destination, settings.password, report, library::validateVersion,
                            )
                            checkSource()
                            count
                        }
                    }
                    RetentionReview(report.toList(), if (settings.encrypted) ::archive else null) {
                        exclusive {
                            versions.verify()
                            home.state.write(path, selection.encode(), previous)
                        }
                    }
                }
            }
        }
    }

    override suspend fun previewRetention(
        settings: VaultSettings, keepRecent: Int, pinned: Set<String>,
    ): List<RetainedVersion> {
        val ids = pinned.toSet()
        return exclusive { open(settings).previewRetention(keepRecent, ids) }
    }

    override suspend fun restore(settings: VaultSettings, version: VaultVersion) = exclusive {
        val versions = open(settings)
        library.reviewVersion(versions.read(version.id))
    }

    override suspend fun recover(settings: VaultSettings, version: VaultVersion) = exclusive {
        library.reviewPersonalFields(open(settings).read(version.id))
    }

    override suspend fun sync(settings: VaultSettings): VaultReview = exclusive { preview(settings) }

    override suspend fun reviewOriginals(settings: VaultSettings): VaultReview = exclusive {
        require(settings.encrypted)
        val review = prepareOriginals(library, open(settings, "images"))
        VaultReview(review.localChanges, review.remoteChanges, emptyList(), review.changes) { keys ->
            exclusive { review.confirm(keys) }
        }
    }

    private suspend fun unlock(schedule: Schedule): Plan {
        val text = BackupCipher.decrypt(schedule.sealed, home.keys.getOrCreate(keyId))
        val saved = Json.decodeFromString(Plan.serializer(), text)
        check(saved.hours == schedule.hours && saved.hours in setOf(1, 6, 24, 168))
        return saved
    }

    private suspend fun currentSchedule() = home.state.read("schedule")?.let(::plan) ?: throw VaultChanged()

    override suspend fun watchStatus() = exclusive {
        home.state.read("schedule")?.let { plan(it).watch.status(home.state) } ?: DeviceWatchStatus()
    }

    override suspend fun watchDestination(destination: VaultDestination?): Unit = exclusive {
        val bytes = home.state.read("schedule") ?: throw VaultChanged()
        val schedule = plan(bytes)
        if (destination != null && (destination !is SavedDestination || destination.sealed != schedule.sealed))
            throw VaultChanged()
        save(schedule.withWatch(PointerWatch(enabled = destination != null)), bytes)
    }

    override suspend fun checkSavedSync(): Unit = exclusive {
        val bytes = home.state.read("schedule") ?: return@exclusive
        val schedule = plan(bytes)
        if (!schedule.watch.due(now())) return@exclusive
        val next = try {
            val settings = unlock(schedule).settings()
            val versions = Versions.open(SyncPointerStore(home.connect(settings)), settings, "sync")
            schedule.watch.checked(now(), versions, home.state)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            schedule.watch.failed(now())
        }
        save(schedule.withWatch(next), bytes)
    }

    override suspend fun savedDestination(): VaultDestination = exclusive {
        val schedule = currentSchedule()
        SavedDestination(unlock(schedule), schedule.sealed)
    }

    override suspend fun syncSaved(destination: VaultDestination): VaultReview = exclusive {
        val schedule = currentSchedule()
        if (destination !is SavedDestination || destination.sealed != schedule.sealed) throw VaultChanged()
        preview(unlock(schedule).settings(), schedule.sealed)
    }

    // Replacing or disabling the plan invalidates pending reviews. Background runs update
    // timestamps only, so they cannot redirect a review or unnecessarily invalidate it.
    private suspend fun preview(settings: VaultSettings, sealed: String? = null): VaultReview {
        val versions = open(settings, "sync")
        val anchor = "anchors/" + versions.namespace
        val mark = home.state.read(anchor)
        val local = library.exportVersion(false)
        val remote = versions.current?.let { versions.read(it).let(library::cleanJournal) }
        if (remote == null && mark != null) throw VaultChanged()
        val base = mark?.decodeToString()?.let {
            if (it == versions.current) remote else versions.read(it).let(library::cleanJournal)
        }
        val merge = JournalMerge(local, remote, base)
        val incoming = merge.changes.count { it.incoming }
        return VaultReview(
            merge.changes.size - incoming, incoming, merge.conflicts.toList(), merge.changes.toList(),
            refresh = {
                exclusive {
                    if (sealed != null && currentSchedule().sealed != sealed) throw VaultChanged()
                    if (versions.versionChanged() || !mark.contentEquals(home.state.read(anchor))) {
                        preview(settings, sealed)
                    } else null
                }
            },
        ) { keys ->
            val selected = keys.toSet()
            exclusive {
                suspend fun checkLocal() {
                    if (sealed != null && currentSchedule().sealed != sealed) throw VaultChanged()
                    if (!mark.contentEquals(home.state.read(anchor)) || library.exportVersion(false) != local)
                        throw VaultChanged()
                }
                checkLocal()
                val (shared, target) = merge.result(selected)
                val clean = library.cleanJournal(shared)
                library.cleanJournal(target)
                val onlyPull = remote != null && incoming == merge.changes.size && selected.size == merge.conflicts.size
                val id = if (onlyPull) {
                    versions.verify()
                    checkNotNull(versions.current)
                } else {
                    versions.publish(clean, false) { checkLocal() }.id
                }
                // The CAS winner published the union. A racing local edit still aborts the local
                // transaction. Never advance the shared ancestor until both operations succeeded.
                library.applyMerged(local, target)
                home.state.write(anchor, id.encodeToByteArray(), mark)
            }
        }
    }

    private val keyId = home.id
    private fun plan(bytes: ByteArray) = Json.decodeFromString(Schedule.serializer(), bytes.decodeToString())

    private suspend fun save(value: Schedule, expected: ByteArray?) {
        val bytes = Json.encodeToString(Schedule.serializer(), value).encodeToByteArray()
        home.state.write("schedule", bytes, expected)
    }

    override suspend fun schedule(settings: VaultSettings, hours: Int): Unit = exclusive {
        require(hours in setOf(0, 1, 6, 24, 168))
        if (hours == 0) {
            home.state.delete("schedule")
            home.keys.delete(keyId)
        } else {
            val existing = home.state.read("schedule")
            val plan = Plan(settings.target, settings.location, settings.username, settings.token,
                settings.encrypted, settings.password, settings.artwork, hours)
            val secret = home.keys.getOrCreate(keyId)
            val sealed = BackupCipher.encrypt(Json.encodeToString(Plan.serializer(), plan), secret)
            // The user explicitly confirms this first backup. Validate credentials before enabling a timer.
            takeSnapshot(settings)
            save(Schedule(hours, sealed, now(), null), existing)
        }
    }

    override suspend fun status() = exclusive {
        val schedule = home.state.read("schedule")?.let(::plan)
        VaultSchedule(schedule?.hours ?: 0, schedule?.last, schedule?.failure != null)
    }

    override suspend fun runIfDue(): Unit = exclusive {
        val bytes = home.state.read("schedule") ?: return@exclusive
        val schedule = plan(bytes)
        val elapsed = now() - (schedule.last ?: 0)
        if (elapsed in 0 until schedule.hours * 3_600_000L) return@exclusive
        if (schedule.failure != null && now() - schedule.failure in 0 until 900_000L) return@exclusive
        try {
            takeSnapshot(unlock(schedule).settings())
            save(Schedule(schedule.hours, schedule.sealed, now(), null, schedule.watch), bytes)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            save(Schedule(schedule.hours, schedule.sealed, schedule.last, now(), schedule.watch), bytes)
            throw failure
        }
    }
}

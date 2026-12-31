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
private val intervals = setOf(1, 6, 24, 168, 720)
private val retentionCounts = setOf(3, 7, 14, 30)

@Serializable
private class Plan(
    val target: VaultTarget, val location: String, val username: String, val token: String,
    val encrypted: Boolean, val password: String, val artwork: Boolean, val hours: Int,
) {
    fun settings() = VaultSettings(target, location, username, token, encrypted, password, artwork)
}

@Serializable
private data class Schedule(
    val hours: Int, val sealed: String, val last: Long?, val failure: Long?,
    val watch: PointerWatch = PointerWatch(),
    // Device-local digest only. Reading a schedule must never unlock credentials or connect a vault.
    val localPolicy: String? = null,
    val rolling: Boolean = false,
) {
    init {
        require(localPolicy == null || Regex("retention/[a-f0-9]{64}").matches(localPolicy))
    }

    fun withWatch(value: PointerWatch) = copy(watch = value)
    fun finished(at: Long, success: Boolean) =
        copy(last = if (success) at else last, failure = if (success) null else at)

    fun status(policy: ByteArray?): VaultSchedule = VaultSchedule(hours, last, failure != null,
        policy?.let { RetentionPolicy.read(it).keepRecent }, localPolicy?.let { sealed.encodeToByteArray().digest() })
}

private class SavedDestination(plan: Plan, val sealed: String) :
    VaultDestination(plan.target, plan.location.trim(), plan.encrypted)

internal class JournalVault(
    private val library: SqlLibraryBackup,
    private val home: VaultHome,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : BackupVault, OriginalExchange, VaultRetention, DeviceWatch {
    override val absoluteDirectories get() = home.lock != null
    override val rollingArchives get() = home.saveRolling != null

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

    override suspend fun sync(settings: VaultSettings): VaultReview = sync(settings, MatchPolicy())

    override suspend fun sync(settings: VaultSettings, policy: MatchPolicy): VaultReview =
        exclusive { preview(settings, policy) }

    override suspend fun reviewOriginals(settings: VaultSettings): VaultReview = exclusive {
        require(settings.encrypted)
        val review = prepareOriginals(library, open(settings, "images"))
        VaultReview(review.localChanges, review.remoteChanges, emptyList(), review.changes) { keys ->
            exclusive { review.confirm(keys) }
        }
    }

    private suspend fun seal(settings: VaultSettings, hours: Int, secret: String): String {
        val plan = Plan(settings.target, settings.location, settings.username, settings.token,
            settings.encrypted, settings.password, settings.artwork, hours)
        return BackupCipher.encrypt(Json.encodeToString(Plan.serializer(), plan), secret)
    }

    private suspend fun unlock(schedule: Schedule, secret: String? = null): Plan {
        val text = BackupCipher.decrypt(schedule.sealed, secret ?: home.keys.getOrCreate(keyId))
        val saved = Json.decodeFromString(Plan.serializer(), text)
        check(saved.hours == schedule.hours && saved.hours in intervals)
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

    override suspend fun syncSaved(destination: VaultDestination): VaultReview = syncSaved(destination, MatchPolicy())

    override suspend fun syncSaved(destination: VaultDestination, policy: MatchPolicy): VaultReview = exclusive {
        val schedule = currentSchedule()
        if (destination !is SavedDestination || destination.sealed != schedule.sealed) throw VaultChanged()
        preview(unlock(schedule).settings(), policy, schedule.sealed)
    }

    // Replacing or disabling the plan invalidates pending reviews. Background runs update
    // timestamps only, so they cannot redirect a review or unnecessarily invalidate it.
    private suspend fun preview(settings: VaultSettings, policy: MatchPolicy, sealed: String? = null): VaultReview {
        val versions = open(settings, "sync")
        val anchor = "anchors/" + versions.namespace
        val mark = home.state.read(anchor)
        val local = library.exportVersion(false)
        val remote = versions.current?.let { versions.read(it).let(library::cleanJournal) }
        if (remote == null && mark != null) throw VaultChanged()
        val base = mark?.decodeToString()?.let {
            if (it == versions.current) remote else versions.read(it).let(library::cleanJournal)
        }
        fun compare(matches: Map<MediaRef, MediaRef>, matching: WorkPairPlan<VaultReview>?): VaultReview {
            val merge = JournalMerge(local, remote, base, matches)
            val incoming = merge.changes.count { it.incoming }
            return VaultReview(
                merge.changes.size - incoming, incoming, merge.conflicts.toList(), merge.changes.toList(),
                matching = matching,
                refresh = {
                    exclusive {
                        if (sealed != null && currentSchedule().sealed != sealed) throw VaultChanged()
                        if (versions.versionChanged() || !mark.contentEquals(home.state.read(anchor))) {
                            preview(settings, policy, sealed)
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
                    val onlyPull = matches.isEmpty() && remote != null && incoming == merge.changes.size &&
                        selected.size == merge.conflicts.size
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

        val pairs = if (remote == null) emptyList() else suggestedWorkMatches(local, remote, policy)
        val matching = if (pairs.isEmpty()) null else WorkPairPlan(pairs) { choices ->
            exclusive {
                if (sealed != null && currentSchedule().sealed != sealed) throw VaultChanged()
                if (versions.versionChanged() || !mark.contentEquals(home.state.read(anchor)) ||
                    library.exportVersion(false) != local) throw VaultChanged()
                compare(choices, null)
            }
        }
        return compare(emptyMap(), matching)
    }

    private val keyId = home.id
    private fun plan(bytes: ByteArray) = Json.decodeFromString(Schedule.serializer(), bytes.decodeToString())

    private suspend fun save(value: Schedule, expected: ByteArray?) {
        home.state.write("schedule", value.encode(), expected)
    }

    override suspend fun schedule(settings: VaultSettings, hours: Int): Unit = exclusive {
        require(hours == 0 || hours in intervals)
        if (hours == 0) {
            home.state.delete("schedule")
            home.keys.delete(keyId)
        } else {
            val existing = home.state.read("schedule")
            val sealed = seal(settings, hours, home.keys.getOrCreate(keyId))
            // The user explicitly confirms this first backup. Validate credentials before enabling a timer.
            takeSnapshot(settings)
            save(Schedule(hours, sealed, now(), null), existing)
        }
    }

    private fun Schedule.encode() = Json.encodeToString(Schedule.serializer(), this).encodeToByteArray()

    override suspend fun scheduleLocal(settings: VaultSettings, hours: Int, keepRecent: Int): Unit = exclusive {
        require(settings.target == VaultTarget.LOCAL && settings.encrypted)
        require(hours in intervals && keepRecent in retentionCounts)
        if (home.state.read("schedule") != null) throw VaultChanged()
        val sealed = seal(settings, hours, home.keys.getOrCreate(keyId))
        val versions = open(settings)
        val path = retentionPath(settings, versions.namespace)
        val previous = home.state.read(path)
        val policy = verifiedPolicy(versions, previous, keepRecent)
        // Only enabling takes a first snapshot. Changing preferences must not create a new version.
        versions.publish(library.exportVersion(settings.artwork), settings.artwork)
        val rolling = rollingArchives && settings.location.isBlank()
        if (rolling) checkNotNull(home.saveRolling)(library, settings, keepRecent)
        val schedule = Schedule(hours, sealed, now(), null, localPolicy = path, rolling = rolling)
        home.state.writeLocalSchedule(schedule.encode(), null, path, policy, previous)
    }

    override suspend fun updateLocalSchedule(expected: VaultSchedule, hours: Int, keepRecent: Int): Unit = exclusive {
        require(hours in intervals && (keepRecent in retentionCounts || keepRecent == expected.keepRecent))
        val bytes = home.state.read("schedule") ?: throw VaultChanged()
        val current = plan(bytes)
        val path = current.localPolicy ?: throw VaultChanged()
        val previous = home.state.read(path) ?: throw VaultChanged()
        if (current.status(previous) != expected) throw VaultChanged()
        val secret = home.keys.getOrCreate(keyId)
        val settings = unlock(current, secret).settings()
        if (settings.target != VaultTarget.LOCAL || !settings.encrypted) throw VaultChanged()
        val versions = Versions.open(RetentionSource(home.connect(settings)), settings, "head")
        if (versions.current == null || retentionPath(settings, versions.namespace) != path) throw VaultChanged()
        val sealed = if (current.hours == hours) current.sealed else seal(settings, hours, secret)
        val policy = verifiedPolicy(versions, previous, keepRecent)
        val schedule = current.copy(hours = hours, sealed = sealed)
        home.state.writeLocalSchedule(schedule.encode(), bytes, path, policy, previous)
    }

    private suspend fun verifiedPolicy(versions: Versions, previous: ByteArray?, count: Int): ByteArray {
        val policy = RetentionPolicy(1, count, RetentionPolicy.read(previous).pins)
        versions.previewRetention(count, policy.pins.toSet())
        return policy.encode()
    }

    override suspend fun status() = exclusive {
        val schedule = home.state.read("schedule")?.let(::plan) ?: return@exclusive VaultSchedule()
        schedule.status(schedule.localPolicy?.let { home.state.read(it) })
    }

    override suspend fun runIfDue(): Unit = exclusive {
        val bytes = home.state.read("schedule") ?: return@exclusive
        val schedule = plan(bytes)
        val elapsed = now() - (schedule.last ?: 0)
        if (elapsed in 0 until schedule.hours * 3_600_000L) return@exclusive
        if (schedule.failure != null && now() - schedule.failure in 0 until 900_000L) return@exclusive
        try {
            val settings = unlock(schedule).settings()
            takeSnapshot(settings)
            if (schedule.rolling) {
                check(settings.target == VaultTarget.LOCAL && settings.location.isBlank() && settings.encrypted)
                val policy = home.state.read(checkNotNull(schedule.localPolicy)) ?: throw VaultChanged()
                checkNotNull(home.saveRolling)(library, settings, RetentionPolicy.read(policy).keepRecent)
            }
            save(schedule.finished(now(), success = true), bytes)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            save(schedule.finished(now(), success = false), bytes)
            throw failure
        }
    }
}

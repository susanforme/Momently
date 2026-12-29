package app.momently.data

import app.momently.data.servers.*
import app.momently.media.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class ServerRunnerTest {
    private class Vault : TokenVault {
        val tokens = mutableMapOf<String, String>()
        var unavailable = false

        override suspend fun read(profile: ServerProfile): String? = tokens[profile.id]
        override suspend fun write(profile: ServerProfile, token: String) {
            check(!unavailable)
            tokens[profile.id] = token
        }
        override suspend fun delete(profile: ServerProfile) {
            tokens.remove(profile.id)
        }
    }

    private class Api : ServerApi {
        val catalog = listOf("a", "b", "c").associateWith {
            RemoteItem(it, MediaKind.MOVIE, "Film $it", favorite = false)
        }.toMutableMap()
        val reads = mutableListOf<String>()
        val restores = mutableListOf<String>()
        val logouts = mutableListOf<String>()
        var beforeRead: suspend (String) -> Unit = {}
        var beforeAccountRead: suspend (String) -> Unit = {}
        var restoreError: ServerError? = null
        var logins = 0

        override suspend fun authenticate(
            id: String, name: String, baseUrl: String, username: String, password: String,
        ) = ServerSession(
            ServerProfile(id, ServerKind.JELLYFIN, name, baseUrl, "server", username, username),
            "session-${++logins}",
        )

        override suspend fun restore(profile: ServerProfile, token: String): ServerSession {
            restores += token
            restoreError?.let { throw ServerFailure(it) }
            return ServerSession(profile, token)
        }

        override suspend fun logout(session: ServerSession) {
            logouts += session.token
        }

        override suspend fun item(session: ServerSession, remoteId: String): RemoteItem {
            reads += remoteId
            beforeAccountRead(session.profile.id)
            beforeRead(remoteId)
            return catalog.getValue(remoteId)
        }

        override suspend fun views(session: ServerSession): List<ServerView> = error("No library scans expected")
        override suspend fun items(session: ServerSession, viewId: String, offset: Int): ServerPage = error("No imports expected")
        override suspend fun favorite(session: ServerSession, remoteId: String, value: Boolean): Unit = error("Unexpected push")
        override suspend fun markPlayed(session: ServerSession, remoteId: String): Unit = error("Unexpected push")
        override suspend fun updateField(session: ServerSession, id: String, field: PlaybackField, value: Long): Unit =
            error("Unexpected push")
    }

    private class Fixture(private val path: Path) {
        val api = Api()
        val vault = Vault()
        val scheduled = mutableListOf<Boolean>()
        var library = openMediaLibrary(path)
        var manager = open()

        private fun open() = ManagedServers(library.servers, { api }, vault = vault, schedule = { scheduled += it })

        suspend fun login(name: String = "Alice") =
            manager.login(ServerKind.JELLYFIN, "Home", "https://media.test", name, "synthetic")

        suspend fun seed(options: SyncOptions): ServerProfile {
            val profile = login()
            library.servers.apply(profile.id, "films", api.catalog.values.map { ImportChoice(it, null) })
            manager.configure(profile, options)
            return profile
        }

        fun restart() {
            close()
            library = openMediaLibrary(path)
            manager = open()
        }

        fun close() {
            manager.close()
            library.close()
        }
    }

    private fun withLibrary(test: suspend Fixture.() -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("momently-runner")
        try {
            val fixture = Fixture(dir.resolve("library.db"))
            try {
                withTimeout(15_000) { fixture.test() }
            } finally {
                fixture.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private val periodic = SyncOptions(remember = true, intervalMinutes = 15)

    @Test
    fun rememberIsExplicitAndSchedulingTracksTheLastEnabledAccount() = withLibrary {
        val alice = login()
        val bob = login("Bob")
        assertTrue(vault.tokens.isEmpty())
        assertFalse(manager.runDue())
        vault.unavailable = true
        assertEquals(ServerError.VAULT, assertFailsWith<ServerFailure> { manager.configure(alice, periodic) }.reason)
        assertEquals(SyncOptions(), manager.status(alice).options)
        assertTrue(scheduled.isEmpty())
        vault.unavailable = false
        manager.configure(alice, periodic)
        manager.configure(bob, periodic)
        manager.signOut(alice)
        assertEquals(listOf(true, true, true), scheduled)
        assertEquals(setOf(bob.id), vault.tokens.keys)
        assertEquals(listOf("session-1"), api.logouts)
        assertEquals(setOf(bob.id), manager.connected.first())
        manager.reconnect(alice, "new")
        assertFalse(alice.id in vault.tokens)
        assertEquals(SyncOptions(), manager.status(alice).options)
        manager.remove(bob)
        assertFalse(scheduled.last())
        assertTrue(vault.tokens.isEmpty())
        assertFalse(manager.runDue())
    }

    @Test
    fun rememberedManualAccountRestoresInForegroundWithoutSchedulingWork() = withLibrary {
        val profile = seed(SyncOptions(remember = true))
        restart()
        assertFalse(manager.runDue())
        assertTrue(api.restores.isEmpty())
        coroutineScope {
            val monitor = launch { manager.maintain() }
            manager.connected.first { profile.id in it }
            monitor.cancelAndJoin()
        }
        assertEquals(listOf(false, false), scheduled)
        assertEquals(listOf("session-1"), api.restores)
        assertTrue(api.reads.isEmpty())
        assertTrue(manager.status(profile).history.isEmpty())
    }

    @Test
    fun restoringAStoredSessionHonorsDueTimeWithoutWritingOnEitherSide() = withLibrary {
        val profile = seed(periodic)
        val id = library.servers.bindings(profile.id).single { it.remoteId == "a" }.ref.id
        library.movies.setFavorite(id, true)
        library.movies.setRating(id, 15)
        library.movies.addWatch(id, WatchDraft(null, "Local viewing"))
        library.movies.setPosition(id, 482)
        api.catalog["a"] = api.catalog.getValue("a").copy(played = false, positionTicks = 0)
        api.catalog["b"] = api.catalog.getValue("b").copy(favorite = true, played = true, positionTicks = 35)
        val original = library.movies.entries.first()
        restart()
        assertTrue(manager.runDue())
        assertEquals(listOf("session-1"), api.restores)
        assertEquals(1, api.logins)
        val report = manager.status(profile).history.single()
        assertEquals(SyncOutcome.SUCCESS, report.outcome)
        assertEquals(2, report.conflicts)
        assertEquals(original, library.movies.entries.first())
        assertTrue(manager.runDue())
        assertEquals(listOf("a", "b", "c"), api.reads)
        assertEquals(1, manager.status(profile).history.size)
        manager.signOut(profile)
        restart()
        assertFalse(manager.runDue())
        assertEquals(1, api.restores.size)
    }

    @Test
    fun cancellationRecordsAPauseAndReleasesTheLeaseForManualResumeAfterRestart() = withLibrary {
        val profile = seed(periodic)
        api.catalog["a"] = api.catalog.getValue("a").copy(favorite = true)
        val started = CompletableDeferred<Unit>()
        api.beforeRead = {
            if (it == "b") {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        coroutineScope {
            val task = launch { manager.runDue() }
            started.await()
            assertEquals(1, manager.progress.first().getValue(profile.id).checked)
            assertEquals(ServerError.BUSY, assertFailsWith<ServerFailure> { manager.runSync(profile) }.reason)
            task.cancelAndJoin()
        }
        assertTrue(manager.progress.first().isEmpty())
        val paused = manager.status(profile).history.single()
        assertEquals(SyncOutcome.PAUSED, paused.outcome)
        assertEquals(1, paused.conflicts)
        assertTrue(library.movies.entries.first().none { it.favorite })
        api.beforeRead = {}
        restart()
        val resumed = manager.runSync(profile)
        assertEquals(SyncOutcome.SUCCESS, resumed.outcome)
        assertEquals(2, resumed.checked)
        assertEquals(listOf("a", "b", "b", "c"), api.reads)
    }

    @Test
    fun transientOfflineFailureBacksOffAndResumesFromTheFailedItem() = withLibrary {
        val profile = seed(periodic)
        api.beforeRead = { if (it == "c") throw ServerFailure(ServerError.OFFLINE) }
        assertTrue(manager.runDue())
        val status = manager.status(profile)
        val report = status.history.single()
        assertEquals(SyncOutcome.RETRY, report.outcome)
        assertEquals(2, report.checked)
        assertEquals(report.at + 60_000, status.nextAt)
        api.beforeRead = {}
        assertTrue(manager.runDue())
        assertEquals(listOf("a", "b", "c"), api.reads)
        assertEquals(1, manager.runSync(profile).checked)
        assertEquals(listOf("a", "b", "c", "c"), api.reads)
        assertEquals(3, manager.runSync(profile).checked)
    }

    @Test
    fun aSlowServerCannotBlockAnIndependentAccount() = withLibrary {
        val alice = seed(periodic)
        val bob = login("Bob")
        library.servers.apply(bob.id, "films", listOf(ImportChoice(api.catalog.getValue("a"), null)))
        manager.configure(bob, periodic)
        val otherStarted = CompletableDeferred<Unit>()
        api.beforeAccountRead = { id ->
            if (id == alice.id) otherStarted.await() else otherStarted.complete(Unit)
        }
        assertTrue(manager.runDue())
        assertEquals(3, manager.status(alice).history.single().checked)
        assertEquals(1, manager.status(bob).history.single().checked)
    }

    @Test
    fun invalidTokensAreDiscardedButNetworkFailuresKeepTheSavedSession() = withLibrary {
        val profile = seed(periodic)
        restart()
        api.restoreError = ServerError.OFFLINE
        assertEquals(SyncOutcome.RETRY, manager.runSync(profile).outcome)
        assertEquals("session-1", vault.tokens[profile.id])
        api.restoreError = ServerError.AUTH
        assertEquals(SyncOutcome.AUTH, manager.runSync(profile).outcome)
        assertTrue(vault.tokens.isEmpty())
        assertEquals(SyncOutcome.AUTH, manager.runSync(profile).outcome)
        assertEquals(2, api.restores.size)
        manager.reconnect(profile, "replacement")
        assertEquals("session-2", vault.tokens[profile.id])
        assertEquals(SyncOutcome.SUCCESS, manager.runSync(profile).outcome)
    }

    @Test
    fun lateAuthFailureCannotEraseAReplacementCredential() = withLibrary {
        val profile = seed(periodic)
        api.beforeRead = {
            vault.tokens[profile.id] = "replacement"
            throw ServerFailure(ServerError.AUTH)
        }
        assertEquals(SyncOutcome.AUTH, manager.runSync(profile).outcome)
        assertEquals("replacement", vault.tokens[profile.id])
        assertTrue(manager.connected.first().isEmpty())
    }
}

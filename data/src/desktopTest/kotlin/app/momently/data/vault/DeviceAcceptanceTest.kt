package app.momently.data.vault

import app.momently.data.ArchiveInput
import app.momently.data.ArchiveReport
import app.momently.data.SqlLibraryBackup
import app.momently.data.exportComplete
import app.momently.data.openMediaLibrary
import app.momently.data.reviewComplete
import app.momently.media.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.encoding.Base64
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*
import okio.Path.Companion.toPath

class DeviceAcceptanceTest {
    private val steam = StoreGame(GameStore.STEAM, "fixture-account", "620", "Workshop puzzle", 120)
    private val image = ByteArrayOutputStream().apply {
        check(ImageIO.write(BufferedImage(32, 24, BufferedImage.TYPE_INT_RGB), "png", this))
    }.toByteArray()

    private class Input(bytes: ByteArray) : ArchiveInput {
        private val stream = DataInputStream(bytes.inputStream())
        override fun readFully(bytes: ByteArray) = stream.readFully(bytes)
        override fun exhausted() = stream.read() < 0
        override fun close() = stream.close()
    }

    // Serve the exact same objects to the HTTP adapters and the journal's local-folder adapter.
    // There is no copy or transformation of the journal between the two transports.
    private class Endpoint(val folder: Path, val github: Boolean) {
        private val repo = "/repos/demo/archive"
        private val base = if (github) "$repo/contents/momently/" else "/archive/"
        private val storage = LocalStore(folder.toString().toPath(), null)
        private var loseReply = true
        var writes = 0
            private set

        fun client() = HttpClient(MockEngine) {
            followRedirects = false
            engine {
                addHandler { request ->
                    val path = request.url.encodedPath
                    assertEquals(if (github) "api.github.com" else "dav.example", request.url.host)
                    if (github && path == repo) {
                        return@addHandler respondOk("""{"private":true,"full_name":"demo/archive","default_branch":"main"}""")
                    }
                    if (github && path == "$repo/contents") return@addHandler respondOk("[]")
                    assertTrue(path.startsWith(base))
                    val key = path.removePrefix(base)
                    if (request.method.value == "PROPFIND") {
                        assertFalse(github)
                        assertEquals("", key)
                        return@addHandler respond(
                            """<response><collection/><status>HTTP/1.1 200 OK</status></response>""",
                            HttpStatusCode.fromValue(207),
                        )
                    }
                    if (request.method.value == "MKCOL") {
                        assertTrue(!github && key in setOf("objects/", "versions/"))
                        return@addHandler respond("", HttpStatusCode.MethodNotAllowed)
                    }
                    val old = storage.read(key)
                    val sha = old?.digest()?.take(40)
                    val tag = sha?.let { "\"$it\"" }
                    if (request.method == HttpMethod.Get) {
                        if (old == null) return@addHandler respond("", HttpStatusCode.NotFound)
                        if (!github) return@addHandler respond(old, headers = headersOf(HttpHeaders.ETag, checkNotNull(tag)))
                        assertEquals("main", request.url.parameters["ref"])
                        return@addHandler respondOk(buildJsonObject {
                            put("type", "file")
                            put("size", old.size)
                            put("encoding", "base64")
                            put("path", "momently/$key")
                            put("sha", checkNotNull(sha))
                            put("content", Base64.encode(old))
                        }.toString())
                    }
                    assertEquals(HttpMethod.Put, request.method)
                    val body = request.body.toByteArray()
                    val bytes = if (github) {
                        val payload = Json.parseToJsonElement(body.decodeToString()).jsonObject
                        assertEquals("main", payload.getValue("branch").jsonPrimitive.content)
                        assertEquals(sha, payload["sha"]?.jsonPrimitive?.content)
                        Base64.decode(payload.getValue("content").jsonPrimitive.content)
                    } else {
                        assertEquals(tag, request.headers[HttpHeaders.IfMatch])
                        assertEquals(if (old == null) "*" else null, request.headers[HttpHeaders.IfNoneMatch])
                        body
                    }
                    storage.write(key, bytes, old)
                    writes++
                    if (key == "sync" && loseReply) {
                        loseReply = false
                        return@addHandler respond("", HttpStatusCode.ServiceUnavailable)
                    }
                    respond("", when {
                        old == null -> HttpStatusCode.Created
                        github -> HttpStatusCode.OK
                        else -> HttpStatusCode.NoContent
                    })
                }
            }
        }

        fun files() = folder.toFile().walkTopDown().filter { it.isFile }
            .associate { it.relativeTo(folder.toFile()).invariantSeparatorsPath to it.readBytes().digest() }

        suspend fun remote(client: HttpClient): Versions {
            val location = if (github) "demo/archive" else "https://dav.example/archive/"
            val store = remoteVaultStore(github, location, "demo", "fixture-token", client)
            return Versions.open(store, VaultSettings(encrypted = false), "sync")
        }
    }

    private suspend fun MediaLibrary.record(rating: Int): Game {
        // Independent manual records exercise aliasing. A store-only import derives the same ID on both devices.
        val id = games.saveGame(null, GameDraft(steam.title, "PC", rating = rating),
            checkNotNull(GamePage.Steam.resolve(steam.externalId)))
        val plan = games.previewStoreGames(listOf(steam))
        assertEquals(StoreAction.REVIEW, plan.single().action)
        assertEquals(id, games.confirmStoreGames(plan).single())
        games.logSession(id, LocalDate(2025, 1, 5), 12, "Same session text")
        return games.games.first().single()
    }

    private suspend fun MediaLibrary.review(settings: VaultSettings) = checkNotNull(backup.vault).sync(settings)

    private suspend fun MediaLibrary.assertMerged(expectedId: String, events: Set<String>, settings: VaultSettings) {
        val game = games.games.first().single()
        assertEquals(expectedId, game.id)
        assertEquals(18, game.details.rating)
        assertEquals(steam, game.holdings.single().item)
        assertEquals(120L, game.totalMinutes)
        assertEquals(24L, game.manualMinutes)
        assertEquals(events, game.sessions.map { it.id }.toSet())
        val review = review(settings)
        assertTrue(review.changes.isEmpty() && review.conflicts.isEmpty())
    }

    private suspend fun roundTrip(root: Path, source: MediaLibrary, shot: Screenshot, settings: VaultSettings, events: Set<String>) {
        val password = "acceptance archive"
        val bytes = ByteArrayOutputStream().let { out ->
            assertEquals(ArchiveReport(1, emptyList()), source.backup.exportComplete(null, password, out::write))
            out.toByteArray()
        }
        assertFalse(shot.id in bytes.decodeToString())
        val path = root.resolve("restored.db")
        val target = openMediaLibrary(path)
        try {
            var document = bytes
            val changed = target.backup.reviewComplete(password) { Input(document) }
            assertEquals(1, changed.summary.originals)
            assertTrue(target.games.games.first().isEmpty())
            // A modified ZIP footer is encountered after the screenshot has been staged.
            document = bytes.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
            assertFailsWith<IllegalArgumentException> { changed.confirm() }
            assertTrue(target.games.games.first().isEmpty())
            assertTrue(target.screenshots.list().first().isEmpty())
            assertFalse(root.resolve("restored.db.originals").toFile().walkTopDown().any { it.isFile })
            val review = target.backup.reviewComplete(password) { Input(bytes) }
            review.confirm()
            assertFailsWith<LibraryNotEmptyException> { review.confirm() }
        } finally {
            target.close()
        }
        val reopened = openMediaLibrary(path)
        try {
            reopened.assertMerged(shot.draft.gameId, events, settings)
            assertEquals(source.backup.exportJson(), reopened.backup.exportJson())
            val restored = reopened.screenshots.list(shot.draft.gameId).first().single()
            assertEquals(shot.id, restored.id)
            assertEquals(shot.draft, restored.draft)
            assertEquals(image.digest(), restored.sha256)
            assertContentEquals(image, reopened.screenshots.read(shot.id))
        } finally {
            reopened.close()
        }
    }

    private fun scenario(github: Boolean) = runBlocking {
        val root = Files.createTempDirectory("device-acceptance")
        val a = openMediaLibrary(root.resolve("a.db"))
        val b = openMediaLibrary(root.resolve("b.db"))
        try {
            val first = a.record(16)
            val second = b.record(14)
            assertNotEquals(first.id, second.id)
            val events = setOf(first.sessions.single().id, second.sessions.single().id)
            assertEquals(2, events.size)
            val shot = a.screenshots.add(ScreenshotDraft(
                first.id, "private-capture.png", sessionId = first.sessions.single().id,
                description = "fixture-only-description", capturedAt = "2025-01-05T19:04:17", source = "STEAM",
            ), image)
            val folder = root.resolve("shared")
            val settings = VaultSettings(location = folder.toString(), encrypted = false)
            val server = Endpoint(folder.resolve("momently-v1"), github)
            server.client().use { client ->
                val sql = a.backup as SqlLibraryBackup
                val journal = sql.cleanJournal(sql.exportVersion(false))
                // The server persisted the pointer before the first request returned an error.
                assertFailsWith<IllegalStateException> { server.remote(client).publish(journal, false) }
                val initial = server.files()
                assertTrue("sync" in initial)
                val writes = server.writes
                val retry = server.remote(client)
                val result = retry.publish(journal, false)
                assertEquals(retry.current, result.id)
                assertEquals(0, result.changedBlocks)
                assertEquals(writes, server.writes)
                assertEquals(initial, server.files())
                a.review(settings).confirm(emptySet())

                val sourceBefore = a.backup.exportJson()
                val before = b.backup.exportJson()
                val skipped = b.review(settings)
                assertEquals("rating", skipped.conflicts.single().field)
                assertEquals(sourceBefore, a.backup.exportJson())
                assertEquals(before, b.backup.exportJson())
                assertEquals(initial, server.files())
                val stale = b.review(settings)
                a.games.saveGame(first.id, first.details.copy(rating = 18))
                a.review(settings).confirm(emptySet())
                val newer = server.files()
                assertTrue(retry.versionChanged())
                assertFailsWith<VaultChanged> { stale.confirm(setOf(stale.conflicts.single().key)) }
                assertEquals(before, b.backup.exportJson())
                assertEquals(newer, server.files())
                val next = assertNotNull(checkNotNull(stale.refresh).invoke())
                val rating = next.conflicts.single()
                assertEquals("9.0", rating.remote)
                next.confirm(setOf(rating.key))
                a.review(settings).confirm(emptySet())
                a.assertMerged(first.id, events, settings)
                b.assertMerged(second.id, events, settings)
                assertTrue(b.screenshots.list().first().isEmpty())
                assertEquals(shot, a.screenshots.list(first.id).first().single())

                val merged = server.remote(client)
                val records = merged.read(checkNotNull(merged.current))
                assertTrue(first.id in records && second.id in records)
                val published = server.files()
                assertTrue("images" !in published && "head" !in published)
                val privateValues = listOf(shot.id, shot.sha256, shot.draft.fileName, shot.draft.description,
                    shot.relativePath, checkNotNull(shot.draft.capturedAt), Base64.encode(image), "fixture-token")
                for (key in published.keys) {
                    val contents = Files.readAllBytes(server.folder.resolve(key)).decodeToString()
                    assertTrue(privateValues.none { it in key || it in contents })
                    assertFalse(image.decodeToString() in contents)
                }
                roundTrip(root, a, shot, settings, events)
                assertEquals(published, server.files())
            }
        } finally {
            a.close()
            b.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test fun githubLostReplyAndSteamRecovery() = scenario(github = true)
    @Test fun webDavLostReplyAndSteamRecovery() = scenario(github = false)
}

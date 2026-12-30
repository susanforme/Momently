package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.Artwork
import app.momently.media.Screenshot
import app.momently.media.ScreenshotDraft
import app.momently.media.ScreenshotGame
import app.momently.media.ScreenshotLibrary
import app.momently.media.inspectArtwork
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.IOException

private const val PREVIEW_LIMIT = 64L * 1024 * 1024

internal class ScreenshotStore(
    private val db: MomentlyDatabase,
    private val files: ArtworkFiles,
) : ScreenshotLibrary {
    private val queries = db.screenshotsQueries
    private val originals = ScreenshotFiles(files.library)

    override val games = queries.eligibleGames(::ScreenshotGame).asFlow().mapToList(Dispatchers.IO)

    private fun rows(removed: Long, gameId: String) = queries.listedScreenshots(removed, gameId) {
        id, game, name, platform, edition, session, time, description, source, path, digest, size, width, height ->
        val draft = ScreenshotDraft(game, name, platform, edition, session, time, description, source)
        Screenshot(id, draft, path, digest, size, width.toInt(), height.toInt())
    }.asFlow().mapToList(Dispatchers.IO)

    override fun list(gameId: String?) = rows(0L, gameId.orEmpty())
    override fun removed() = rows(1L, "")

    internal fun originalBytes() = queries.allAssets().executeAsList().sumOf {
        originals.size(it.relative_path) ?: 0L
    }

    private fun checkOwner(gameId: String, sessionId: String?, restoring: Boolean = false) {
        val trashed = db.managementQueries.ownerState("GAME", gameId).executeAsOneOrNull()
        check(trashed != null && (restoring || !trashed))
        if (sessionId != null) {
            val session = queries.sessionOwner(sessionId).executeAsOneOrNull()
            check(session?.game_id == gameId && (restoring || session.trashed_at == null))
        }
    }

    override suspend fun add(draft: ScreenshotDraft, bytes: ByteArray, id: String) = withContext(Dispatchers.IO) {
        artworkWrites.withLock { insert(draft, bytes, id, restoring = false) }
    }

    // Nested SQLDelight transactions carry rollback hooks up to the enclosing record restore.
    internal fun restore(draft: ScreenshotDraft, bytes: ByteArray, id: String) =
        insert(draft, bytes, id, restoring = true)

    private fun insert(draft: ScreenshotDraft, bytes: ByteArray, id: String, restoring: Boolean): Screenshot {
        require(Uuid.parse(id).toString() == id)
        val image = inspectArtwork(bytes)
        val digest = bytes.originalDigest()
        val size = bytes.size.toLong()
        return db.transactionWithResult {
            checkOwner(draft.gameId, draft.sessionId, restoring)
            val existing = queries.assetByDigest(digest).executeAsOneOrNull()
            val path = if (existing == null) {
                val published = originals.publish(draft, bytes, digest)
                afterRollback { originals.discard(published) }
                queries.registerAsset(digest, published, size, image.width.toLong(), image.height.toLong())
                published
            } else {
                check(existing.byte_count == size && originals.read(existing.relative_path, size, digest) != null)
                existing.relative_path
            }
            queries.protectCopies(digest)
            queries.linkScreenshot(
                id, digest, draft.gameId, draft.sessionId, draft.platform, draft.edition, draft.fileName,
                draft.capturedAt, draft.precision, draft.description, draft.source,
            )
            Screenshot(id, draft, path, digest, size, image.width, image.height)
        }
    }

    override suspend fun read(id: String) = withContext(Dispatchers.IO) {
        queries.assetByLink(id, 0L).executeAsOneOrNull()?.let {
            originals.read(it.relative_path, it.byte_count, it.digest)
        }
    }

    override suspend fun thumbnail(id: String, refresh: Boolean, render: suspend (Artwork) -> ByteArray): Artwork? =
        withContext(Dispatchers.IO) {
            val asset = queries.assetByLink(id, 0L).executeAsOneOrNull() ?: return@withContext null
            val key = originals.previewKey(asset.relative_path) ?: return@withContext null
            if (!refresh && originals.size(asset.relative_path) == asset.byte_count) {
                val cached = try {
                    files.readThumbnail(key)?.let { inspectArtwork(it) }
                } catch (_: IllegalArgumentException) {
                    null
                }
                if (cached != null && maxOf(cached.width, cached.height) <= 480) return@withContext cached
            }
            val bytes = originals.read(asset.relative_path, asset.byte_count, asset.digest) ?: return@withContext null
            val preview = render(inspectArtwork(bytes))
            val image = inspectArtwork(preview)
            require(maxOf(image.width, image.height) <= 480)
            artworkWrites.withLock {
                if (queries.assetByLink(id, 0L).executeAsOneOrNull() != asset) return@withContext null
                try {
                    files.saveThumbnail(key, preview)
                    queries.cachePreview(asset.digest, key, preview.size.toLong())
                    var total = 0L
                    for (row in queries.cachedPreviews().executeAsList()) {
                        total += row.byte_count
                        if (total > PREVIEW_LIMIT) {
                            queries.forgetPreview(row.file_key)
                            files.discardThumbnail(row.file_key)
                        }
                    }
                } catch (_: IOException) {
                    // Cache writes are optional. A verified original can always reconstruct the preview.
                }
            }
            image
        }

    private suspend fun edit(ids: Set<String>, update: (String) -> Long) = withContext(Dispatchers.IO) {
        require(ids.isNotEmpty())
        db.transaction {
            for (id in ids) check(update(id) == 1L)
        }
    }

    override suspend fun reassign(
        ids: Set<String>, gameId: String, platform: String?, edition: String?, sessionId: String?,
    ) = edit(ids) {
        checkOwner(gameId, sessionId)
        queries.reassignScreenshot(gameId, platform, edition, sessionId, it).value
    }

    override suspend fun describe(id: String, description: String) =
        edit(setOf(id)) { queries.describeScreenshot(description, it).value }

    override suspend fun remove(ids: Set<String>) = edit(ids) { queries.setRemoved(1L, it).value }
    override suspend fun undo(ids: Set<String>) = edit(ids) { queries.setRemoved(0L, it).value }

    override suspend fun purge(ids: Set<String>) = withContext(Dispatchers.IO) {
        require(ids.isNotEmpty())
        artworkWrites.withLock {
            db.transaction {
                for (id in ids) {
                    val asset = checkNotNull(queries.assetByLink(id, 1L).executeAsOneOrNull())
                    check(queries.purgeRemoved(id).value == 1L)
                    if (queries.releaseAsset(asset.digest).value == 1L) {
                        afterCommit {
                            originals.discard(asset.relative_path)
                            originals.previewKey(asset.relative_path)?.let(files::discardThumbnail)
                        }
                    }
                }
            }
        }
    }
}

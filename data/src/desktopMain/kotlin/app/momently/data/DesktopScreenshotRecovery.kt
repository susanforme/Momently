package app.momently.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.momently.db.MomentlyDatabase
import app.momently.media.ScreenshotDraft
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.Properties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// Both snapshots have already been verified by the host and are locked for the whole call.
// Never create, upgrade or recover a journal on either path.
private fun <T> Path.withSnapshot(
    readOnly: Boolean, action: (MomentlyDatabase, ArtworkFiles) -> T,
): T {
    require(isAbsolute && parent?.parent != null && this == normalize() && this == toRealPath())
    require(!toString().replace('\\', '/').startsWith("//"))
    require(fileSystem.separator == "\\" || '\\' !in toString())
    check(Files.isRegularFile(this, NOFOLLOW_LINKS))
    if ("unix" in fileSystem.supportedFileAttributeViews()) {
        check((Files.getAttribute(this, "unix:nlink", NOFOLLOW_LINKS) as Number).toLong() == 1L)
    }
    for (suffix in listOf("-wal", "-shm", "-journal")) {
        check(Files.notExists(resolveSibling("$fileName$suffix"), NOFOLLOW_LINKS))
    }
    val originals = resolveSibling("$fileName.originals")
    check(Files.notExists(originals, NOFOLLOW_LINKS) || Files.isDirectory(originals, NOFOLLOW_LINKS))
    val files = ArtworkFiles(originals.toString(), resolveSibling("$fileName.cache").toString())
    val mode = if (readOnly) "ro&immutable=1" else "rw"
    val driver = JdbcSqliteDriver(
        url = "jdbc:sqlite:${toUri().toASCIIString()}?mode=$mode",
        properties = Properties().apply { setProperty("foreign_keys", "true") },
    )
    try {
        driver.executeQuery(null, "PRAGMA user_version", { cursor ->
            check(cursor.next().value && cursor.getLong(0) == MomentlyDatabase.Schema.version)
            QueryResult.Value(Unit)
        }, 0).value
        return action(MomentlyDatabase(driver), files)
    } finally {
        driver.close()
    }
}

/**
 * Reattach local gallery associations to an unused recovery candidate. Missing games stay
 * in the safety snapshot. Return the number of such associations, including deleted ones.
 */
suspend fun reattachDesktopScreenshots(
    safetyDatabase: Path, restoredDatabase: Path,
): Int = withContext(Dispatchers.IO) {
    require(!Files.isSameFile(safetyDatabase, restoredDatabase))
    require(!safetyDatabase.parent.startsWith(restoredDatabase.parent) &&
        !restoredDatabase.parent.startsWith(safetyDatabase.parent))
    safetyDatabase.withSnapshot(readOnly = true) { safety, sourceFiles ->
        val originals = ScreenshotFiles(sourceFiles.library)
        val privateDigests = safety.privateDigests(sourceFiles)
        restoredDatabase.withSnapshot(readOnly = false) { restored, files ->
            val gallery = ScreenshotStore(restored, files)
            val queries = restored.screenshotsQueries
            restored.transactionWithResult {
                check(queries.allAssets().executeAsList().isEmpty())
                // Even a purged or unmatchable screenshot can have an identical ordinary
                // cover in an older version. Keep it out of subsequent image transfers.
                for (digest in privateDigests) {
                    ensureActive()
                    queries.protectCopies(digest)
                }
                var unmatched = 0
                for (removed in listOf(0L, 1L)) {
                    val rows = safety.screenshotsQueries.listedScreenshots(removed, "").executeAsList()
                    for (row in rows) {
                        ensureActive()
                        if (restored.managementQueries.ownerState("GAME", row.game_id).executeAsOneOrNull() == null) {
                            unmatched++
                            continue
                        }
                        val session = row.session_id?.takeIf {
                            queries.sessionOwner(it).executeAsOneOrNull()?.game_id == row.game_id
                        }
                        val draft = ScreenshotDraft(row.game_id, row.file_name, row.platform, row.edition,
                            session, row.captured_at, row.description, row.source)
                        val bytes = checkNotNull(originals.read(row.relative_path, row.byte_count, row.digest))
                        val shot = gallery.restore(draft, bytes, row.id)
                        check(shot.width.toLong() == row.width && shot.height.toLong() == row.height)
                        if (removed == 1L) check(queries.setRemoved(1L, row.id).value == 1L)
                    }
                }
                ensureActive()
                unmatched
            }
        }
    }
}

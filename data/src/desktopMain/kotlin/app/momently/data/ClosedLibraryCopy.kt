package app.momently.data

import app.momently.db.MomentlyDatabase
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.sql.Connection
import java.sql.DriverManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

private fun Path.info() = Files.readAttributes(this, BasicFileAttributes::class.java, NOFOLLOW_LINKS)

private fun Path.checkLocation() {
    require(isAbsolute && parent?.parent != null && this == normalize())
    require(!toString().replace('\\', '/').startsWith("//"))
    require(fileSystem.separator == "\\" || '\\' !in toString())
    require(generateSequence(parent) { it.parent }.all { Files.isDirectory(it, NOFOLLOW_LINKS) })
}

// A hard-linked database may use sidecars under a different name. Never snapshot such an alias.
private fun Path.checkSingleFile() {
    check(Files.isRegularFile(this, NOFOLLOW_LINKS))
    if ("unix" in fileSystem.supportedFileAttributeViews()) {
        check((Files.getAttribute(this, "unix:nlink", NOFOLLOW_LINKS) as Number).toLong() == 1L)
    }
}

private fun Path.originals() = resolveSibling("$fileName.originals")

private data class Original(val size: Long?, val digest: String?)

private fun Connection.inspectLibrary(): Map<String, Original> = buildMap {
    createStatement().use { sql ->
        sql.execute("PRAGMA trusted_schema = OFF")
        sql.executeQuery("PRAGMA user_version").use { rows ->
            check(rows.next() && rows.getLong(1) == MomentlyDatabase.Schema.version)
        }
        sql.executeQuery("PRAGMA integrity_check").use { rows ->
            check(rows.next() && rows.getString(1) == "ok" && !rows.next())
        }
        sql.executeQuery("PRAGMA foreign_key_check").use { rows -> check(!rows.next()) }
        // Early file imports lack a stored digest. These still require a byte-for-byte copy.
        sql.executeQuery("""
            SELECT a.file_key, i.byte_count, i.digest FROM artwork a
            LEFT JOIN original_integrity i ON i.file_key = a.file_key WHERE a.art_source = 'FILE'
            UNION ALL SELECT relative_path, byte_count, digest FROM screenshot_asset
        """.trimIndent()).use { rows ->
            while (rows.next()) {
                val key = checkNotNull(rows.getString(1))
                val size = rows.getLong(2).takeUnless { rows.wasNull() }
                check(put(key, Original(size, rows.getString(3))) == null)
            }
        }
    }
}

private fun readOnlyDatabase(path: Path): Connection =
    DriverManager.getConnection("jdbc:sqlite:${path.toUri().toASCIIString()}?mode=ro")

private fun snapshot(source: Path, temp: Path): Map<String, Original> {
    // SQLite reads committed WAL frames and generates an independent, single-file database.
    // Never use immutable=1 here: it can hide uncheckpointed transactions.
    val expected = readOnlyDatabase(source).use { db ->
        val references = db.inspectLibrary()
        db.prepareStatement("VACUUM INTO ?").use {
            it.setString(1, temp.toString())
            it.execute()
        }
        references
    }
    FileChannel.open(temp, WRITE, NOFOLLOW_LINKS).use { it.force(true) }
    readOnlyDatabase(temp).use { check(it.inspectLibrary() == expected) }
    return expected
}

private fun CoroutineContext.stream(path: Path, output: FileChannel? = null): Original {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(128 * 1024)
    var count = 0L
    Files.newInputStream(path, NOFOLLOW_LINKS).use { input ->
        while (true) {
            ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
            count += read
            if (output != null) {
                val chunk = ByteBuffer.wrap(buffer, 0, read)
                while (chunk.hasRemaining()) output.write(chunk)
            }
        }
    }
    return Original(count, digest.digest().toHexString())
}

// Keep only the entries created by this attempt. Never recursively delete the selected folder.
private class CreatedFiles {
    private val owned = mutableListOf<Pair<Path, BasicFileAttributes>>()

    fun track(path: Path): Path {
        owned.add(path to path.info())
        return path
    }

    fun cleanUp(failure: Throwable) {
        for ((path, original) in owned.asReversed()) {
            try {
                if (Files.notExists(path, NOFOLLOW_LINKS)) continue
                path.checkLocation()
                val now = path.info()
                if (!now.isSymbolicLink && now.fileKey() == original.fileKey() &&
                    (now.fileKey() != null || now.creationTime() == original.creationTime())) {
                    Files.delete(path)
                }
            } catch (error: Exception) {
                failure.addSuppressed(error)
            }
        }
    }
}

private fun CoroutineContext.copyOriginals(
    source: Path, target: Path, manifest: Map<String, Original>, created: CreatedFiles,
) {
    val missing = manifest.toMutableMap()
    if (!Files.notExists(source, NOFOLLOW_LINKS)) {
        Files.walk(source).use { paths ->
            for (path in paths.iterator()) {
                ensureActive()
                val relative = source.relativize(path)
                val destination = target.resolve(relative)
                destination.checkLocation()
                val attributes = path.info()
                if (attributes.isDirectory) {
                    created.track(Files.createDirectory(destination))
                    continue
                }
                path.checkSingleFile()
                created.track(Files.createFile(destination))
                val original = FileChannel.open(destination, WRITE, NOFOLLOW_LINKS).use { file ->
                    stream(path, file).also { file.force(true) }
                }
                check(original.size == attributes.size() && original == stream(destination))
                // Match discovered paths against SQLite. Never resolve a path supplied by a row.
                missing.remove(relative.joinToString("/"))?.let { expected ->
                    if (expected.digest != null) check(expected == original)
                }
            }
        }
    }
    check(missing.isEmpty()) { "Missing library originals" }
}

/**
 * Run at startup with exclusive ownership of the closed library. Both arguments are
 * absolute database paths. Cache files, device vaults, backup history and keys stay behind.
 * The caller switches the active location only after opening the verified copy.
 */
suspend fun copyClosedLibrary(
    source: Path, destination: Path, lock: DesktopDirectoryLock? = null,
): Unit = withContext(Dispatchers.IO) {
    source.checkLocation()
    destination.checkLocation()
    source.checkSingleFile()
    val folder = destination.parent
    val reserved = lock?.reserved(folder)
    val report = DesktopWorkingDirectory(source).inspect(folder, reserved)
    check(report.issue == null) { "Library directory unavailable: ${report.issue}" }
    val created = CreatedFiles()
    try {
        val temp = created.track(Files.createTempFile(folder, ".momently-", ".part"))
        val manifest = snapshot(source, temp)
        coroutineContext.copyOriginals(source.originals(), destination.originals(), manifest, created)
        ensureActive()
        destination.checkLocation()
        check(folder.toRealPath() == report.target)
        Files.newDirectoryStream(folder).use { entries ->
            check(entries.all { it == temp || it == destination.originals() || it == reserved })
            lock?.reserved(folder)
        }
        // Publish last. ATOMIC_MOVE may replace an existing target even without REPLACE_EXISTING.
        Files.move(temp, destination)
    } catch (failure: Throwable) {
        created.cleanUp(failure)
        throw failure
    }
}

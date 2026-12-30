package app.momently.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.momently.db.MomentlyDatabase
import app.momently.media.MediaLibrary
import app.momently.data.vault.VaultHome
import app.momently.data.vault.scheduleKey
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

private data class DesktopPaths(val database: Path, val cache: Path)

private fun desktopPaths(): DesktopPaths {
    val home = Path.of(System.getProperty("user.home"))
    val os = System.getProperty("os.name")
    fun envPath(key: String) = System.getenv(key)?.takeIf { it.isNotBlank() }?.let { Path.of(it) }
    val folder = when {
        os.startsWith("Mac") -> home.resolve("Library/Application Support/Momently")
        os.startsWith("Windows") ->
            (envPath("LOCALAPPDATA") ?: home.resolve("AppData/Local")).resolve("Momently")
        else -> (envPath("XDG_DATA_HOME")?.takeIf { it.isAbsolute } ?: home.resolve(".local/share"))
            .resolve("momently")
    }
    val cache = when {
        os.startsWith("Mac") -> home.resolve("Library/Caches/Momently")
        os.startsWith("Windows") -> folder.resolve("Cache")
        else -> (envPath("XDG_CACHE_HOME")?.takeIf { it.isAbsolute } ?: home.resolve(".cache")).resolve("momently")
    }
    return DesktopPaths(folder.resolve(DATABASE_NAME), cache.resolve("artwork"))
}

fun defaultDesktopDatabase(): Path = desktopPaths().database.toAbsolutePath()

fun openMediaLibrary(): MediaLibrary = with(desktopPaths()) { openMediaLibrary(database, cache) }

fun openMediaLibrary(path: Path): MediaLibrary =
    openMediaLibrary(path, path.resolveSibling(path.fileName.toString() + ".cache"))

private fun openMediaLibrary(path: Path, cache: Path): MediaLibrary {
    val file = path.toAbsolutePath()
    Files.createDirectories(file.parent)
    val driver = JdbcSqliteDriver(
        url = "jdbc:sqlite:${file.toUri().toASCIIString()}",
        properties = Properties().apply { setProperty("foreign_keys", "true") },
        schema = MomentlyDatabase.Schema,
    )
    try {
        // The JDBC schema helper upgrades old databases but silently accepts newer ones.
        val version = driver.executeQuery(null, "PRAGMA user_version", { cursor ->
            check(cursor.next().value)
            QueryResult.Value(cursor.getLong(0))
        }, 0).value
        check(version == MomentlyDatabase.Schema.version) { "Unsupported database version" }
        val real = file.toRealPath()
        val originals = real.resolveSibling(real.fileName.toString() + ".originals")
        val home = VaultHome(real.toString() + ".vault", scheduleKey(), lock = { name, publish ->
            java.nio.channels.FileChannel.open(
                Path.of(name), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE,
                java.nio.file.LinkOption.NOFOLLOW_LINKS,
            ).use { channel -> channel.lock().use { publish() } }
        }, saveRolling = { backup, settings, keep ->
            rollingBackups(backup, scheduled = true).save(keep) { emit ->
                backup.exportComplete(null, settings.password, settings.artwork, emit)
            }
        })
        return SqlMediaLibrary(driver, ArtworkFiles(originals.toString(), cache.toString()), home, real.toString())
    } catch (failure: Throwable) {
        driver.close()
        throw failure
    }
}

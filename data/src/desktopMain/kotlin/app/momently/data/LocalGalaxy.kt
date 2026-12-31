package app.momently.data

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.SQLException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val GALAXY_DB = "galaxy-2.0.db"
private val galaxyNumber = Regex("[1-9][0-9]{0,19}")
private val releaseKey = Regex("[a-z]+_[A-Za-z0-9_.:-]{1,200}")
private data class GalaxyGame(val key: String, val user: String)

private fun galaxyRoots(): Pair<File, File> {
    val home = File(System.getProperty("user.home"))
    return when {
        System.getProperty("os.name").startsWith("Mac") ->
            File("/Users/Shared/GOG.com/Galaxy/Storage") to File(home, "Library/Application Support/GOG.com/Galaxy/Applications")
        System.getProperty("os.name").startsWith("Windows") ->
            File(System.getenv("ProgramData") ?: "C:/ProgramData", "GOG.com/Galaxy/storage") to
                File(System.getenv("LOCALAPPDATA") ?: File(home, "AppData/Local").path, "GOG.com/Galaxy/Applications")
        else -> File(home, ".wine/drive_c/ProgramData/GOG.com/Galaxy/storage") to
            File(home, ".wine/drive_c/users/${System.getProperty("user.name")}/AppData/Local/GOG.com/Galaxy/Applications")
    }
}

// Open existing client files only. A normal read transaction sees committed WAL changes too.
private fun readGalaxyDb(file: File, read: Connection.() -> Unit) {
    if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || file.length() == 0L) return
    if (listOf("-wal", "-shm", "-journal").any { Files.isSymbolicLink(File(file.path + it).toPath()) }) return
    try {
        DriverManager.getConnection("jdbc:sqlite:${file.toPath().toUri().toASCIIString()}?mode=ro").use { db ->
            db.createStatement().use {
                it.execute("PRAGMA query_only=ON")
                it.execute("PRAGMA trusted_schema=OFF")
                it.execute("PRAGMA busy_timeout=300")
            }
            db.autoCommit = false
            db.read()
            db.rollback()
        }
    } catch (_: SQLException) {
        // A Galaxy upgrade or a busy database must not erase a previous observation.
    }
}

private fun Connection.rows(sql: String, read: ResultSet.() -> Unit) {
    createStatement().use { st ->
        st.executeQuery(sql).use { rows -> while (rows.next()) rows.read() }
    }
}

private fun Connection.tables() = buildSet {
    rows("SELECT lower(name) FROM sqlite_master WHERE type='table' LIMIT 1000") { add(getString(1)) }
}

private fun Connection.columns(table: String): Set<String> = buildSet {
    rows("PRAGMA table_info($table)") { add(getString(2).lowercase()) }
}

private fun String?.label(max: Int = 1024) =
    orEmpty().trim().replace(Regex("[\\p{Cc}]+"), " ").take(max)

private fun galaxyTitle(raw: String): String {
    val title = try {
        when (val data = Json.parseToJsonElement(raw)) {
            is JsonPrimitive -> data.content
            is JsonObject -> (data["title"] as? JsonPrimitive)?.content
            else -> null
        }
    } catch (_: IllegalArgumentException) { raw }
    return title.label()
}

private fun galaxyTime(raw: String?): Long? {
    val value = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val seconds = value.toLongOrNull()?.let { if (it >= 1_000_000_000_000L) it / 1000 else it }
        ?: runCatching { Instant.parse(value).epochSecond }.getOrNull()
        ?: runCatching { LocalDateTime.parse(value.replace(' ', 'T')).toEpochSecond(ZoneOffset.UTC) }.getOrNull()
    return seconds?.takeIf { it in 1..253402300799L }
}

private class GalaxyCatalog(private val platform: PlatformSource) {
    private val prefix = platform.name.lowercase() + "_"
    private val titles = mutableMapOf<GalaxyGame, String>()
    private val clients = mutableMapOf<String, String>()
    private val observations = mutableMapOf<GalaxyGame, MutableMap<String, PlatformAward>>()
    private val full = mutableSetOf<GalaxyGame>()

    fun readCatalog(db: Connection) = with(db) {
        val tables = tables()
        if (platform == PlatformSource.GOG) {
            if ("products" in tables && columns("Products").containsAll(listOf("id", "name"))) rows("SELECT id, substr(name,1,1024) FROM Products LIMIT 20000") {
                titles[GalaxyGame("gog_" + getString(1), "")] = getString(2).label()
            }
            if ("productauthorizations" in tables && columns("ProductAuthorizations").containsAll(listOf("clientid", "productid"))) {
                // Only the public client/product identifiers are needed to link local gameplay directories.
                rows("SELECT clientId, productId FROM ProductAuthorizations LIMIT 20000") {
                    val client = getString(1).orEmpty()
                    val product = getString(2).orEmpty()
                    if (client.matches(galaxyNumber) && product.matches(galaxyNumber)) clients[client] = "gog_$product"
                }
            }
        }
        if ("gamepieces" in tables && "gamepiecetypes" in tables) {
            val owner = if ("userid" in columns("GamePieces")) "g.userId" else "NULL"
            rows("""SELECT g.releaseKey, $owner, g.value FROM GamePieces g
                JOIN GamePieceTypes t ON t.id=g.gamePieceTypeId
                WHERE g.releaseKey GLOB '$prefix*' AND t.type IN ('originalTitle','title')
                AND length(g.value) BETWEEN 1 AND 4096 ORDER BY t.type LIMIT 50000""") {
                val id = GalaxyGame(getString(1), getString(2).orEmpty())
                galaxyTitle(getString(3)).takeIf { it.isNotEmpty() }?.let { titles[id] = it }
            }
        }
        if ("userachievements" !in tables) return@with
        val owners = if ("libraryreleases" in tables && "userid" in columns("LibraryReleases"))
            "AND EXISTS (SELECT 1 FROM LibraryReleases r WHERE r.releaseKey=u.gameReleaseKey AND r.userId=u.userId)"
            else ""
        val localized = "localizedachievements" in tables && columns("LocalizedAchievements").containsAll(
            listOf("gamereleasekey", "apikey", "name", "description", "languageid"))
        val details = if (localized) "l.name,l.description" else "NULL,NULL"
        val join = if (localized) """LEFT JOIN (
            SELECT gameReleaseKey, apikey, substr(name,1,1024) name, substr(description,1,2048) description,
                min(languageId) FROM LocalizedAchievements WHERE gameReleaseKey GLOB '$prefix*'
            GROUP BY gameReleaseKey, apikey
            ) l ON l.gameReleaseKey=u.gameReleaseKey AND l.apikey=u.apikey""" else ""
        rows("""SELECT u.gameReleaseKey,u.userId,u.apikey,u.isUnlocked,u.unlockTime,$details FROM UserAchievements u
            $join WHERE u.gameReleaseKey GLOB '$prefix*' AND length(u.apikey) BETWEEN 1 AND 256 $owners LIMIT 100000""") {
            val id = GalaxyGame(getString(1), getString(2).orEmpty())
            if (!id.user.matches(galaxyNumber) || !id.key.matches(releaseKey)) return@rows
            val code = getString(3)
            if (code.isBlank() || code.any(Char::isISOControl)) return@rows
            val unlocked = when (getString(4)) { "1" -> true; "0" -> false; else -> return@rows }
            val item = PlatformAward(code, getString(6).label().ifBlank { code }, unlocked,
                if (unlocked) galaxyTime(getString(5)) else null, getString(7).label(2048), hidden = !unlocked)
            val list = observations.getOrPut(id) { mutableMapOf() }
            if (list[code]?.unlocked != true) list[code] = item
        }
    }

    fun readGameplay(apps: File) {
        if (!Files.isDirectory(apps.toPath(), NOFOLLOW_LINKS)) return
        // The Galaxy game runtime maintains richer definitions than the shared library.
        for ((client, key) in clients) {
            val folder = File(apps, client)
            val gameplay = File(folder, "Gameplay")
            if (Files.isSymbolicLink(folder.toPath()) || !Files.isDirectory(gameplay.toPath(), NOFOLLOW_LINKS)) continue
            val accounts = gameplay.listFiles().orEmpty().filter {
                it.name.matches(galaxyNumber) && Files.isDirectory(it.toPath(), NOFOLLOW_LINKS)
            }
            for (account in accounts.take(64)) {
                val game = GalaxyGame(key, account.name)
                readGalaxyDb(File(account, "gameplay.db")) {
                    val tables = tables()
                    if ("achievement" !in tables || "database_info" !in tables) return@readGalaxyDb
                    var ready = false
                    rows("SELECT value FROM database_info WHERE key='achievements_retrieved'") { ready = getInt(1) == 1 }
                    if (!ready) return@readGalaxyDb
                    val items = mutableMapOf<String, PlatformAward>()
                    var valid = true
                    rows("""SELECT key,name,description,visible_while_locked,unlock_time
                        FROM achievement LIMIT 5001""") {
                        val code = getString(1).orEmpty()
                        if (code.isBlank() || code.length > 256 || code.any(Char::isISOControl) || code in items) {
                            valid = false
                            return@rows
                        }
                        val old = observations[game]?.get(code)
                        val date = old?.unlockedAt ?: galaxyTime(getString(5))
                        items[code] = PlatformAward(code, getString(2).label().ifBlank { old?.name ?: code },
                            old?.unlocked == true || date != null, date, getString(3).label(2048), hidden = getInt(4) == 0)
                    }
                    if (valid && items.size in 1..5000) {
                        val merged = observations.getOrPut(game) { mutableMapOf() }
                        merged.putAll(items)
                        if (merged.size == items.size) full += game
                    }
                }
            }
        }
    }

    fun snapshots() = observations.mapNotNull { (game, awards) ->
        if (awards.size !in 1..5000) return@mapNotNull null
        val title = titles[game] ?: titles[game.copy(user = "")]
        PlatformSnapshot(platform, "GOG Galaxy", game.user, game.key,
            title.orEmpty().ifBlank { "${platform.name} · ${game.key.removePrefix(prefix)}" },
            awards.values.sortedBy { it.code }, complete = game in full)
    }
}

internal fun scanLocalGalaxy(platform: PlatformSource, root: File? = null): List<PlatformSnapshot> {
    if (platform !in setOf(PlatformSource.GOG, PlatformSource.PSN, PlatformSource.EPIC)) return emptyList()
    val (storage, apps) = if (root == null) galaxyRoots() else {
        val folder = listOf(root, File(root, "storage"), File(root, "Storage")).firstOrNull {
            !Files.isSymbolicLink(it.toPath()) && File(it, GALAXY_DB).isFile
        } ?: return emptyList()
        folder to File(root, "Applications")
    }
    val catalog = GalaxyCatalog(platform)
    readGalaxyDb(File(storage, GALAXY_DB)) { catalog.readCatalog(this) }
    if (platform == PlatformSource.GOG) catalog.readGameplay(apps)
    return catalog.snapshots()
}

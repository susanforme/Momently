package app.momently.data

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import java.util.concurrent.CancellationException

private val playerFile = Regex("""UserGameStats_([1-9][0-9]{0,9})_([1-9][0-9]{0,9})\.bin""", RegexOption.IGNORE_CASE)
private val manifestApp = Regex("""(?im)^[ \t]*"appid"[ \t]+"([0-9]+)"[ \t]*$""")
private val manifestName = Regex("""(?im)^[ \t]*"name"[ \t]+"([^"\r\n]{1,512})"[ \t]*$""")

private interface SteamRegistry : StdCallLibrary {
    fun RegGetValueW(
        root: Pointer, subKey: WString, name: WString, flags: Int,
        type: Pointer?, data: CharArray, count: IntByReference,
    ): Int
}

// Read only HKCU\Software\Valve\Steam\SteamPath. A nonstandard drive is common on gaming PCs.
private fun windowsSteamPath(): File? = try {
    val registry = Native.load("Advapi32", SteamRegistry::class.java)
    val path = CharArray(32_768)
    val result = registry.RegGetValueW(
        Pointer.createConstant(-2_147_483_647L), WString("Software\\Valve\\Steam"), WString("SteamPath"),
        2, null, path, IntByReference(path.size * 2),
    )
    if (result == 0) File(path.concatToString().substringBefore('\u0000')).takeIf { it.isAbsolute } else null
} catch (_: LinkageError) { null }

private fun steamHomes(): List<File> = buildList {
    val home = File(System.getProperty("user.home"))
    val os = System.getProperty("os.name").lowercase()
    when {
        os.startsWith("windows") -> {
            readable { windowsSteamPath() }?.let(::add)
            for (key in listOf("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA")) {
                System.getenv(key)?.let { add(File(it, "Steam")) }
            }
        }
        os.startsWith("mac") -> add(home.resolve("Library/Application Support/Steam"))
        else -> {
            System.getenv("XDG_DATA_HOME")?.let { add(File(it, "Steam")) }
            add(home.resolve(".local/share/Steam"))
            add(home.resolve(".steam/steam"))
            add(home.resolve(".steam/root"))
            add(home.resolve(".var/app/com.valvesoftware.Steam/.local/share/Steam"))
            add(home.resolve("snap/steam/common/.local/share/Steam"))
        }
    }
}

private inline fun <T> readable(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    // A locked client file, concurrent refresh or invalid schema only invalidates the affected item.
    null
}

private fun Path.attributes() = Files.readAttributes(this, BasicFileAttributes::class.java, NOFOLLOW_LINKS)

private fun Path.readSnapshot(limit: Int): ByteArray {
    val before = attributes()
    require(before.isRegularFile && before.size() in 1..limit)
    val bytes = Files.newInputStream(this, NOFOLLOW_LINKS).use { it.readNBytes(before.size().toInt() + 1) }
    val after = attributes()
    require(bytes.size.toLong() == before.size() && after.size() == before.size() &&
        after.lastModifiedTime() == before.lastModifiedTime() && after.fileKey() == before.fileKey())
    return bytes
}

private fun Path.manifestTitle(app: String): String? = readable {
    val text = resolve("steamapps/appmanifest_$app.acf").readSnapshot(512 * 1024).decodeToString()
    require(manifestApp.find(text)?.groupValues?.get(1) == app)
    manifestName.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
}

private data class SteamPlayerFile(val account: Long, val app: String, val path: Path, val modified: Long)

private fun playerFiles(stats: Path, home: Path?, automatic: Boolean): List<SteamPlayerFile> {
    val users = home?.resolve("userdata")
    // Some clients cache other players' stats. Require evidence of a local account during discovery.
    val checkAccount = automatic || (users != null && Files.exists(users))
    return Files.newDirectoryStream(stats, "UserGameStats_*.bin").use { paths ->
        paths.asSequence().take(30_000).mapNotNull { path ->
            val match = playerFile.matchEntire(path.fileName.toString()) ?: return@mapNotNull null
            val (id, app) = match.destructured
            val account = id.toUIntOrNull()?.toLong() ?: return@mapNotNull null
            if (app.toUIntOrNull() == null) return@mapNotNull null
            if (checkAccount && (users == null || !Files.isDirectory(users.resolve(id)))) return@mapNotNull null
            val modified = readable { Files.getLastModifiedTime(path, NOFOLLOW_LINKS).toMillis() } ?: return@mapNotNull null
            SteamPlayerFile(account, app, path, modified)
        }.toList()
    }
}

/** Offline only. An explicit selection can name Steam itself, appcache, or the detached stats folder. */
internal fun scanLocalSteam(
    root: File? = null,
    language: String = Locale.getDefault().toLanguageTag(),
): List<PlatformSnapshot> {
    val seen = mutableSetOf<Path>()
    val results = linkedMapOf<Pair<Long, String>, Pair<Long, PlatformSnapshot>>()
    var awardCount = 0
    var textSize = 0L
    for (candidate in root?.let(::listOf) ?: steamHomes()) {
        val base = readable { candidate.toPath().toRealPath() } ?: continue
        val stats = when {
            root == null || Files.isDirectory(base.resolve("appcache/stats")) -> base.resolve("appcache/stats")
            Files.isDirectory(base.resolve("stats")) -> base.resolve("stats")
            else -> base
        }
        if (!seen.add(stats) || !Files.isDirectory(stats, NOFOLLOW_LINKS)) continue
        val home = base.takeIf { stats == it.resolve("appcache/stats") }
        val players = readable { playerFiles(stats, home, root == null) } ?: continue
        for ((app, files) in players.groupBy { it.app }) {
            if (Thread.currentThread().isInterrupted) throw CancellationException()
            val schema = stats.resolve("UserGameStatsSchema_$app.bin")
            val definitions = readable { LocalSteamStats(schema.readSnapshot(16 * 1024 * 1024), app, language) } ?: continue
            val title = home?.manifestTitle(app)
            for (file in files) {
                val key = file.account to app
                if ((results[key]?.first ?: Long.MIN_VALUE) >= file.modified) continue
                val snapshot = readable {
                    definitions.player(file.path.readSnapshot(2 * 1024 * 1024), file.account, title)
                } ?: continue
                awardCount += snapshot.awards.size
                textSize += snapshot.awards.sumOf { it.name.length + it.description.length + it.code.length }
                require(awardCount <= 200_000 && textSize <= 40_000_000L && results.size < 10_000)
                results[key] = file.modified to snapshot
            }
        }
    }
    return results.values.map { it.second }.sortedWith(compareBy({ it.accountId }, { it.externalId }))
}

/** Read only game definitions and image files. No player profile is needed for an existing library. */
class DesktopSteamIconFiles(root: File? = null) : SteamIconFiles {
    private val directories by lazy {
        (root?.let(::listOf) ?: steamHomes()).mapNotNull { candidate ->
            readable {
                val base = candidate.toPath().toRealPath()
                val stats = when {
                    Files.isDirectory(base.resolve("appcache/stats")) -> base.resolve("appcache/stats")
                    Files.isDirectory(base.resolve("stats")) -> base.resolve("stats")
                    root != null -> base
                    else -> return@readable null
                }
                require(stats.toRealPath().startsWith(base))
                stats
            }
        }.distinct()
    }

    override fun definitions(appId: String): Map<String, SteamIcons> {
        require(appId.toUIntOrNull()?.takeIf { it > 0u }?.toString() == appId)
        return directories.firstNotNullOfOrNull { stats ->
            readable {
                val bytes = stats.resolve("UserGameStatsSchema_$appId.bin").readSnapshot(16 * 1024 * 1024)
                LocalSteamStats(bytes, appId, "en").icons
            }
        }.orEmpty()
    }

    override fun readIcon(appId: String, url: String): ByteArray? {
        require(app.momently.data.providers.validSteamAchievementIcon(url, appId))
        val name = url.substringAfterLast('/')
        for (stats in directories) {
            val folders = buildList {
                add(stats.resolve(appId))
                add(stats.resolve("$appId/achievements"))
                add(stats)
                if (stats.parent?.fileName?.toString() == "appcache" && stats.fileName.toString() == "stats") {
                    add(stats.parent.resolve("librarycache/$appId/achievements"))
                    add(stats.parent.resolve("librarycache/$appId"))
                }
            }
            for (dir in folders) {
                val path = dir.resolve(name)
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) continue
                val bytes = readable {
                    require(dir.toRealPath() == dir)
                    val data = path.readSnapshot(512 * 1024)
                    val image = app.momently.media.inspectArtwork(data)
                    require(image.width <= 1024 && image.height <= 1024)
                    require(javax.imageio.ImageIO.read(data.inputStream()) != null)
                    data
                }
                if (bytes != null) return bytes
            }
        }
        return null
    }
}

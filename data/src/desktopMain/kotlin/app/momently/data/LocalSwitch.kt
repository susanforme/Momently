package app.momently.data

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private const val SWITCH_MAX_JSON = 512 * 1024
private val dailyFile = Regex("""pctl-daily-([a-zA-Z0-9_-]{1,100})-(\d{4}-\d{2}-\d{2})\.json""")
private val switchId = Regex("[a-zA-Z0-9_-]{1,100}")
private val ryujinxTitle = Regex("[a-fA-F0-9]{16}")
private val timeSpan = Regex("""(?:(\d{1,7})\.)?(\d{1,2}):([0-5]\d):([0-5]\d)(?:\.\d{1,7})?""")

/** Only read existing activity metadata. Never look in login, save, or system directories. */
internal fun scanLocalSwitch(root: File? = null): List<PlatformSnapshot> {
    if (root != null && !root.switchDirectory()) return emptyList()
    val home = File(System.getProperty("user.home"))
    fun env(name: String) = System.getenv(name)?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isAbsolute }
    val summaries = if (root != null) listOf(root.resolve("summaries"), root) else listOfNotNull(
        env("NXAPI_DATA_PATH")?.resolve("summaries"),
        env("LOCALAPPDATA")?.resolve("nxapi-nodejs/Data/summaries"),
        home.resolve("Library/Application Support/nxapi-nodejs/summaries"),
        (env("XDG_DATA_HOME") ?: home.resolve(".local/share")).resolve("nxapi-nodejs/summaries"),
    )
    val games = if (root != null) listOf(root.resolve("games"), root) else listOfNotNull(
        env("APPDATA")?.resolve("Ryujinx/games"),
        home.resolve("Library/Application Support/Ryujinx/games"),
        (env("XDG_CONFIG_HOME") ?: home.resolve(".config")).resolve("Ryujinx/games"),
        home.resolve(".var/app/org.ryujinx.Ryujinx/config/Ryujinx/games"),
    )
    val activity = linkedMapOf<Pair<String, String>, DailyPlay>()
    val totals = mutableListOf<PlatformSnapshot>()
    var bytes = 0L
    fun read(file: File): JsonObject? {
        val path = file.toPath()
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return null
        val size = Files.size(path)
        if (size !in 1..SWITCH_MAX_JSON.toLong()) return null
        bytes += size
        check(bytes <= 128 * 1024 * 1024)
        val raw = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(SWITCH_MAX_JSON + 1) }
        if (raw.size.toLong() != size) return null
        return try {
            Json.parseToJsonElement(raw.decodeToString().removePrefix("\uFEFF")) as? JsonObject
        } catch (_: SerializationException) { null }
    }
    for (dir in summaries.distinct()) {
        dir.forEachSwitchFile { file ->
            // Files with an extra timestamp are provisional, and can duplicate the final day.
            val (device, date) = dailyFile.matchEntire(file.name)?.destructured ?: return@forEachSwitchFile
            val summary = read(file) ?: return@forEachSwitchFile
            summary.collectDailyPlay(device, date, activity)
        }
    }
    for (dir in games.distinct()) {
        // Ryujinx stores a single local counter for all players. Keep installations separate
        // without persisting the user's filesystem path or claiming a Nintendo account.
        val localId by lazy {
            val digest = MessageDigest.getInstance("SHA-256").digest(dir.canonicalPath.encodeToByteArray())
            "local-" + digest.take(8).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
        }
        dir.forEachSwitchFile { title ->
            val id = title.name.uppercase()
            if (!ryujinxTitle.matches(id) || id.all { it == '0' } || !title.switchDirectory()) return@forEachSwitchFile
            val gui = title.resolve("gui")
            if (!gui.switchDirectory()) return@forEachSwitchFile
            val data = read(gui.resolve("metadata.json")) ?: return@forEachSwitchFile
            val name = data.text("title") ?: data.text("Title") ?: return@forEachSwitchFile
            val minutes = data.totalMinutes() ?: return@forEachSwitchFile
            totals += PlatformSnapshot(PlatformSource.SWITCH, "Ryujinx", localId, id, name, minutes = minutes)
        }
    }
    return activity.mapNotNull { (key, play) ->
        if (play.conflict || play.days.isEmpty()) null
        else PlatformSnapshot(PlatformSource.SWITCH, "nxapi", key.first, key.second, play.title,
            days = play.days.toSortedMap())
    } + totals.distinctBy { it.accountId to it.externalId }
}

private fun File.switchDirectory() = Files.isDirectory(toPath(), NOFOLLOW_LINKS)

private inline fun File.forEachSwitchFile(block: (File) -> Unit) {
    if (!switchDirectory()) return
    Files.newDirectoryStream(toPath()).use { files ->
        var count = 0
        for (entry in files) {
            check(++count <= 20_000)
            block(entry.toFile())
        }
    }
}

private fun JsonObject.text(key: String) =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.length in 1..1024 && it.none(Char::isISOControl) }

private fun JsonObject.entriesFor(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

private class DailyPlay(var title: String, var last: String) {
    val days = mutableMapOf<String, Long>()
    var conflict = false
}

private fun JsonObject.collectDailyPlay(
    device: String, date: String, activity: MutableMap<Pair<String, String>, DailyPlay>,
) {
    if (text("deviceId") != device || text("date") != date) return
    if (text("result") !in setOf("ACHIEVED", "UNACHIEVED")) return
    try { if (LocalDate.parse(date).year < 1) return } catch (_: DateTimeParseException) { return }
    val names = entriesFor("playedApps").associate { it.text("applicationId") to it.text("title") }
    // Device and anonymous totals include overlapping activity. Only account-level entries count.
    for (player in entriesFor("devicePlayers")) {
        val owner = player.text("playerId")?.takeIf(switchId::matches) ?: continue
        for (entry in player.entriesFor("playedApps")) {
            val id = entry.text("applicationId")?.takeIf(switchId::matches) ?: continue
            val name = names[id] ?: continue
            val seconds = entry.text("playingTime")?.toLongOrNull()?.takeIf { it in 60L..86400L } ?: continue
            val key = "$device:$owner" to id
            val game = activity.getOrPut(key) { DailyPlay(name, date) }
            val previous = game.days.put(date, seconds / 60)
            if (previous != null && previous != seconds / 60) game.conflict = true
            if (date > game.last) {
                game.title = name
                game.last = date
            }
        }
    }
}

// .NET TimeSpan's constant format is [days.]hh:mm:ss[.fffffff]. Older metadata uses seconds.
private fun JsonObject.totalMinutes(): Long? {
    val span = text("timespan_played")
    val minutes = if (span == null) 0L else {
        val (days, hours, mins) = timeSpan.matchEntire(span)?.destructured ?: return null
        if (hours.toInt() > 23) return null
        (days.toLongOrNull() ?: 0L) * 1440 + hours.toLong() * 60 + mins.toLong()
    }
    val oldMinutes = text("time_played")?.toDoubleOrNull()?.div(60)?.toLong()
    return (if (minutes > 0) minutes else oldMinutes)?.takeIf { it in 1..UInt.MAX_VALUE.toLong() }
}

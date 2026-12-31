package app.momently.data

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.time.Instant
import kotlin.math.roundToLong
import kotlinx.serialization.json.*

private val epicId = Regex("[A-Za-z0-9_.-]{1,160}")
private const val MAX_EPIC_FILE = 16 * 1024 * 1024

private fun epicLocations(root: File?): List<File> {
    if (root != null) return listOf(root, File(root, "legendary"), File(root, "legendaryConfig/legendary"))
    val home = File(System.getProperty("user.home"))
    val config = System.getenv("XDG_CONFIG_HOME")?.let(::File)?.takeIf { it.isAbsolute } ?: File(home, ".config")
    val heroic = when {
        System.getProperty("os.name").startsWith("Windows") ->
            File(System.getenv("APPDATA")?.let(::File) ?: File(home, "AppData/Roaming"), "heroic")
        System.getProperty("os.name").startsWith("Mac") -> File(home, "Library/Application Support/heroic")
        else -> File(config, "heroic")
    }
    return listOfNotNull(
        System.getenv("LEGENDARY_CONFIG_PATH")?.let(::File)?.takeIf { it.isAbsolute },
        File(config, "legendary"),
        File(heroic, "legendaryConfig/legendary"),
        File(home, ".var/app/com.heroicgameslauncher.hgl/config/heroic/legendaryConfig/legendary"),
    ).distinct()
}

private fun epicManifests(root: File?): File = when {
    root != null -> File(root, "Manifests")
    System.getProperty("os.name").startsWith("Mac") ->
        File("/Users/Shared/Epic Games/EpicGamesLauncher/Data/Manifests")
    System.getProperty("os.name").startsWith("Windows") ->
        File(System.getenv("ProgramData") ?: "C:/ProgramData", "Epic/EpicGamesLauncher/Data/Manifests")
    else -> File(System.getProperty("user.home"), ".wine/drive_c/ProgramData/Epic/EpicGamesLauncher/Data/Manifests")
}

// Only read game manifests, definitions and achievement records. Never inspect launcher sessions or user.json.
private fun epicJson(file: File): JsonObject? {
    if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || file.length() !in 1..MAX_EPIC_FILE) return null
    return try {
        val bytes = Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { it.readNBytes(MAX_EPIC_FILE + 1) }
        if (bytes.size > MAX_EPIC_FILE) return null
        val text = bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
        Json.parseToJsonElement(text) as? JsonObject
    } catch (_: IOException) { null }
    catch (_: IllegalArgumentException) { null }
}

private fun JsonObject.field(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull
private fun JsonObject.obj(name: String) = get(name) as? JsonObject
private fun String?.epicLabel(max: Int = 1024) =
    orEmpty().trim().replace(Regex("[\\p{Cc}]+"), " ").take(max)

internal data class EpicCatalog(val title: String, val item: String?, val schema: JsonObject?)

private fun epicCatalog(dir: File, manifests: File, ids: Set<String>): Map<String, EpicCatalog> {
    val result = mutableMapOf<String, MutableList<EpicCatalog>>()
    var budget = 192L * 1024 * 1024
    for ((folder, extension) in listOf(File(dir, "metadata") to "json", manifests to "item")) {
        if (!Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) continue
        val files = folder.listFiles().orEmpty().filter { it.extension == extension }.take(10000)
        for (file in files) {
            if (file.length() !in 1..MAX_EPIC_FILE) continue
            budget -= file.length()
            if (budget < 0) break
            val row = epicJson(file) ?: continue
            val meta = row.obj("metadata")
            val schema = row.obj("achievements")
            val id = row.field("CatalogNamespace") ?: meta?.field("namespace") ?: schema?.field("namespace") ?: continue
            if (id !in ids || row.field("bIsIncompleteInstall") == "true") continue
            if (schema?.field("namespace")?.let { it != id } == true) continue
            if (meta?.get("mainGameItem") is JsonObject) continue
            val item = (meta?.field("id") ?: row.field("CatalogItemId"))?.takeIf { it.matches(epicId) }
            val title = (row.field("app_title") ?: row.field("DisplayName") ?: meta?.field("title")).epicLabel()
            result.getOrPut(id) { mutableListOf() } += EpicCatalog(title, item, schema)
        }
    }
    return result.mapValues { (id, entries) ->
        // Several editions can share a sandbox. Never bind an arbitrary catalog item.
        val itemIds = entries.mapNotNull { it.item }.distinct()
        if (itemIds.size > 1) EpicCatalog("Epic · $id", null, null)
        else entries.firstOrNull { it.schema != null } ?: entries.first()
    }
}

internal fun epicSnapshot(namespace: String, record: JsonObject, catalog: EpicCatalog?): PlatformSnapshot? {
    val records = record["playerAchievements"] as? JsonArray ?: return null
    if (records.size !in 1..5000) return null
    val definitions = mutableMapOf<String, JsonObject>()
    val schema = catalog?.schema
    val defs = schema?.get("achievements") as? JsonArray
    if (defs != null && defs.size <= 5000) for (entry in defs) {
        val definition = (entry as? JsonObject)?.obj("achievement") ?: continue
        val name = definition.field("name") ?: continue
        if (definitions.put(name, definition) != null) return null
    }
    var account: String? = null
    val awards = mutableMapOf<String, PlatformAward>()
    for (entry in records) {
        val state = (entry as? JsonObject)?.obj("playerAchievement") ?: return null
        val user = state.field("epicAccountId")?.takeIf { it.matches(epicId) } ?: return null
        if (account != null && account != user || state.field("sandboxId") != namespace) return null
        account = user
        val code = state.field("achievementName") ?: return null
        if (code.isBlank() || code.length > 256 || code.any(Char::isISOControl) || code in awards) return null
        val unlocked = state.field("unlocked")?.toBooleanStrictOrNull() ?: return null
        val def = definitions[code]
        val prefix = if (unlocked) "unlocked" else "locked"
        val earned = if (!unlocked) null else state.field("unlockDate")?.let {
            runCatching { Instant.parse(it).epochSecond }.getOrNull()?.takeIf { seconds -> seconds in 1..253402300799L }
        }
        val percent = state.field("progress")?.toDoubleOrNull()?.takeIf { it in 0.0..1.0 }?.let { (it * 100).roundToLong() }
        awards[code] = PlatformAward(
            code, def?.field(prefix + "DisplayName").epicLabel().ifBlank { code }, unlocked, earned,
            def?.field(prefix + "Description").epicLabel(2048),
            hidden = def?.field("hidden") != "false",
            progress = percent, target = percent?.let { 100L },
            tier = def?.obj("tier")?.field("name").epicLabel(32),
        )
    }
    val complete = schema?.field("total_achievements")?.toIntOrNull() == awards.size &&
        definitions.keys == awards.keys && record.field("totalUnlocked")?.toIntOrNull() == awards.values.count { it.unlocked }
    return PlatformSnapshot(PlatformSource.EPIC, "Legendary", account ?: return null, namespace,
        catalog?.title.orEmpty().ifBlank { "Epic · $namespace" }, awards.values.sortedBy { it.code },
        complete = complete, holdingId = catalog?.item?.let { "$namespace:$it" })
}

internal fun scanLocalEpic(root: File? = null): List<PlatformSnapshot> {
    val manifests = epicManifests(root)
    val snapshots = mutableMapOf<Pair<String, String>, PlatformSnapshot>()
    // A Heroic install can share a sandbox with the standalone client. Prefer the newest player cache.
    val caches = epicLocations(root).filter { Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) }
        .map { File(it, "achievements.json") }.sortedByDescending { it.lastModified() }
    for (file in caches) {
        val records = epicJson(file)?.filter { (key, row) -> key.matches(epicId) && row is JsonObject } ?: continue
        if (records.isEmpty() || records.size > 5000) continue
        val catalog = epicCatalog(file.parentFile, manifests, records.keys)
        for ((namespace, row) in records) {
            val item = epicSnapshot(namespace, row as JsonObject, catalog[namespace]) ?: continue
            snapshots.putIfAbsent(item.accountId to namespace, item)
        }
    }
    return snapshots.values.toList()
}

package app.momently.data

import app.momently.data.providers.steamIconUrl
import java.nio.ByteBuffer
import java.nio.ByteOrder

private class SteamValue(
    val text: String? = null,
    val children: Map<String, SteamValue> = emptyMap(),
) {
    operator fun get(key: String) = children[key]
    fun number(key: String) = get(key)?.text?.trim()?.toLongOrNull()

    fun localized(language: String): String? {
        fun String?.usable() = this?.trim()?.takeIf { it.isNotEmpty() }
        return text.usable() ?: get(language)?.text.usable() ?: get("english")?.text.usable()
            ?: children.entries.firstNotNullOfOrNull { (k, v) -> if (k != "token") v.text.usable() else null }
    }
}

/** Binary KeyValues used in the two Steam stats files. Never interpret unknown tags as strings. */
private class SteamValues(private val bytes: ByteArray) {
    private val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private var remainingKeys = 300_000

    private fun string(max: Int): String {
        val start = input.position()
        while (input.get().toInt() != 0) require(input.position() - start <= max)
        return bytes.decodeToString(start, input.position() - 1, throwOnInvalidSequence = true)
    }

    private fun fields(depth: Int): SteamValue {
        require(depth <= 24)
        val fields = linkedMapOf<String, SteamValue>()
        while (input.hasRemaining()) {
            val tag = input.get().toInt()
            if (tag == 8 || tag == 11) return SteamValue(children = fields)
            require(--remainingKeys >= 0)
            val key = string(512).lowercase()
            val value = when (tag) {
                0 -> fields(depth + 1)
                1 -> SteamValue(string(65_536))
                2, 4, 6 -> SteamValue(input.int.toString())
                3 -> SteamValue(input.float.toString())
                5 -> {
                    val length = input.short.toUShort().toInt() * 2
                    require(length <= minOf(input.remaining(), 65_536))
                    val offset = input.position()
                    input.position(offset + length)
                    SteamValue(String(bytes, offset, length, Charsets.UTF_16LE).trimEnd('\u0000'))
                }
                7, 9 -> SteamValue(input.long.toString())
                10 -> SteamValue("0")
                else -> error("Unsupported Steam value")
            }
            require(fields.put(key, value) == null)
        }
        // The implicit top-level container need not be terminated. Its children always must be.
        require(depth == 0)
        return SteamValue(children = fields)
    }

    fun read(): SteamValue = fields(0).also { require(!input.hasRemaining()) }
}

private fun SteamValue.container(field: String, app: String): SteamValue {
    val parent = if (get(field) != null) this else {
        val entry = children.entries.single { it.value[field] != null }
        if (field == "stats" && entry.key.toUIntOrNull() != null) require(entry.key == app)
        entry.value
    }
    parent["appid"]?.let { require(it.text == app) }
    return parent
}

private data class SteamGoal(val stat: String, val min: Long, val max: Long)
private data class SteamBit(
    val group: String,
    val bit: Int,
    val definition: PlatformAward,
    val goal: SteamGoal?,
)

private fun SteamValue.goal(): SteamGoal? {
    fun bound(name: String): Long? {
        val number = get(name)?.text?.toDoubleOrNull() ?: return null
        return number.toLong().takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE && it.toDouble() == number }
    }
    val value = get("value") ?: return null
    if (!value["operation"]?.text.equals("statvalue", ignoreCase = true)) return null
    val stat = value["operand1"]?.text?.lowercase() ?: return null
    val min = bound("min_val") ?: return null
    val max = bound("max_val") ?: return null
    return SteamGoal(stat, min, max).takeIf { max - min > 1 }
}

private fun String.clean(limit: Int): String {
    val raw = take(limit).trim()
    if (raw.none(Char::isISOControl)) return raw
    return buildString { for (c in raw) append(if (c.isISOControl()) ' ' else c) }
}

/** Cache bit indexes are only meaningful within the matching AppID's schema and group. */
internal class LocalSteamStats(schema: ByteArray, private val app: String, language: String) {
    private val bits = mutableListOf<SteamBit>()
    private val counters = mutableMapOf<String, String>()
    val title: String?
    val icons = mutableMapOf<String, SteamIcons>()

    init {
        val game = SteamValues(schema).read().container("stats", app)
        val locale = if (language.startsWith("zh", true)) "schinese" else "english"
        title = (game["gamename"] ?: game["name"])?.localized(locale)?.clean(512)?.ifBlank { null }
        val codes = mutableSetOf<String>()
        for ((group, stat) in checkNotNull(game["stats"]).children) {
            if (group.toUIntOrNull() == null) continue
            if (stat["type"]?.text == "1") stat["name"]?.text?.let { counters[it.lowercase()] = group }
            val entries = stat["bits"]?.children ?: continue
            for ((index, entry) in entries) {
                val position = index.toInt()
                require(position in 0..31 && position.toString() == index && bits.size < 5_000)
                val code = checkNotNull(entry["name"]?.text).trim()
                require(code.length in 1..256 && code.none(Char::isISOControl) && codes.add(code))
                val display = entry["display"]
                fun icon(field: String) = steamIconUrl(app, (display?.get(field) ?: entry[field])?.text)
                icons[code] = SteamIcons(icon("icon"), icon("icon_gray") ?: icon("icongray"))
                val hiddenFlag = display?.get("hidden") ?: entry["hidden"]
                val hidden = hiddenFlag != null && hiddenFlag.text !in setOf("0", "false")
                val award = PlatformAward(
                    code = code,
                    name = display?.get("name")?.localized(locale)?.clean(512)?.ifBlank { null } ?: code,
                    description = display?.get("desc")?.localized(locale)?.clean(2048).orEmpty(),
                    hidden = hidden,
                    unlocked = false,
                )
                bits += SteamBit(group, position, award, entry["progress"]?.goal())
            }
        }
        require(bits.isNotEmpty())
    }

    fun player(bytes: ByteArray, account: Long, manifestTitle: String?): PlatformSnapshot {
        val profile = SteamValues(bytes).read().container("cache", app)
        val steamId = (76_561_197_960_265_728L + account).toString()
        profile["steamid"]?.let { require(it.text == steamId || it.text == account.toString()) }
        profile["accountid"]?.let { require(it.text == account.toString()) }
        val cache = checkNotNull(profile["cache"])
        val awards = bits.mapNotNull { (group, bit, award, goal) ->
            val entry = cache[group] ?: return@mapNotNull null
            val mask = checkNotNull(entry.number("data"))
            require(mask in Int.MIN_VALUE.toLong()..UInt.MAX_VALUE.toLong())
            val unlocked = mask.toInt() and (1 shl bit) != 0
            if (unlocked) {
                val timestamp = entry["achievementtimes"]?.number(bit.toString())?.takeIf { it in 1..4_294_967_295L }
                award.copy(unlocked = true, unlockedAt = timestamp)
            } else {
                val stat = goal?.let { counters[it.stat] }?.let { cache[it]?.number("data") }
                if (goal == null || stat == null || stat !in Int.MIN_VALUE..Int.MAX_VALUE) award
                else award.copy(progress = stat.coerceIn(goal.min, goal.max) - goal.min, target = goal.max - goal.min)
            }
        }
        // Missing groups do not prove a locked state. Exclude them and flag the snapshot as partial.
        require(awards.isNotEmpty())
        return PlatformSnapshot(
            platform = PlatformSource.STEAM, origin = "Steam", accountId = steamId,
            externalId = app, holdingId = app, title = manifestTitle ?: title ?: "Steam #$app",
            awards = awards, complete = awards.size == bits.size,
        )
    }
}

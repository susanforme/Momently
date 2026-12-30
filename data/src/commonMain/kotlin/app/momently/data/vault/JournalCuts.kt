package app.momently.data.vault

import kotlinx.serialization.json.*

// Two independently added cuts with the same display name can carry different histories.
// Preserve both IDs and show the disambiguated local name in the preview before any write.
internal fun distinguishCuts(local: JsonObject, remote: JsonObject): JsonObject {
    val cuts = local["movieEditions"]?.jsonArray ?: return local
    val others = remote["movieEditions"]?.jsonArray ?: return local
    fun JsonObject.field(key: String) = getValue(key).jsonPrimitive.content
    fun JsonObject.key(name: String = field("name")) = field("movieId") to name.lowercase()
    val byId = others.associate { it.jsonObject.field("id") to it.jsonObject }
    val published = byId.values.mapTo(mutableSetOf()) { it.key() }
    val names = cuts.mapTo(published.toMutableSet()) { it.jsonObject.key() }
    val renamed = cuts.map { element ->
        val row = element.jsonObject
        if (row.field("id") in byId || row.key() !in published) return@map row
        val name = row.field("name")
        var number = 2
        var candidate: String
        do {
            val suffix = " (${number++})"
            val prefix = name.take(128 - suffix.length).dropLastWhile { it.isHighSurrogate() }
            candidate = prefix + suffix
        } while (!names.add(row.key(candidate)))
        JsonObject(row + ("name" to JsonPrimitive(candidate)))
    }
    return JsonObject(local + ("movieEditions" to JsonArray(renamed)))
}

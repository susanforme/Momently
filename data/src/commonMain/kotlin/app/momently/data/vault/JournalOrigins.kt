package app.momently.data.vault

import kotlinx.serialization.json.*

private val factFields = mapOf(
    "DEVELOPER" to "developer", "PUBLISHER" to "publisher", "GENRE" to "genre",
    "RELEASE" to "releaseDate", "PLATFORM" to "platform", "EDITION" to "edition",
)

private fun JsonObject.source() = getValue("identity").jsonObject
private fun JsonObject.field(key: String) = getValue(key).jsonPrimitive.content

internal fun JsonObject.factLabel() = listOf(
    source().field("source"), source().field("id"), field("originalTitle"), field("value"),
).joinToString(" · ")

// Tie attribution to the exact value approved by the user. An unrelated field edit
// cannot replace the whole list of credits. Timestamps alone never cause a conflict.
internal fun JsonObject.withFactOrigins(
    left: JsonObject, right: JsonObject, base: JsonObject?,
    choose: (JsonObject?, JsonObject?, JsonObject?) -> JsonElement?,
): JsonObject {
    if ("origins" !in left && "origins" !in right) return this
    fun JsonObject.origins() = get("origins")?.jsonArray.orEmpty().map { it.jsonObject }
        .associateBy { factFields.getValue(it.field("field")) }
    val a = left.origins()
    val b = right.origins()
    val old = base?.origins().orEmpty()
    val saved = (a.keys + b.keys).sorted().mapNotNull { field ->
        val here = a[field]
        val there = b[field]
        val prior = old[field]
        val source = when {
            left[field] != right[field] -> if (get(field) == left[field]) here else there
            here?.minus("savedAtMillis") == there?.minus("savedAtMillis") -> there
            else -> choose(here, there, prior)?.jsonObject
        }
        source?.also { require(it.field("value") == get(field)?.jsonPrimitive?.contentOrNull) }
    }.sortedWith(compareBy({ it.source().field("source") }, { it.field("field") }))
    return if (saved.isEmpty()) this else JsonObject(this + ("origins" to JsonArray(saved)))
}

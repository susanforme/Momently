package app.momently.data.vault

import kotlinx.serialization.json.*

private fun JsonObject.item() = getValue("item").jsonObject
private fun JsonObject.value(field: String) = getValue(field).jsonPrimitive.content
private fun JsonObject.minutes() = item()["minutes"]?.jsonPrimitive?.longOrNull

internal fun JsonObject.holdingKey() = with(item()) {
    listOf(value("store"), value("accountId"), value("externalId"))
}

internal fun JsonObject.holdingLabel() = listOfNotNull(
    item().value("store"), "…" + item().value("accountId").takeLast(4), minutes()?.toString(),
).joinToString(" · ")

// The store reports lifetime counters, never a delta. Missing rows cannot remove ownership.
// Concurrent increases can take the larger value. A decrease against the shared ancestor
// may be a correction, so leave conflicting corrections for the user.
internal fun mergeHoldings(
    left: JsonElement?, right: JsonElement?, base: JsonElement?,
    choose: (JsonObject?, JsonObject?, JsonObject?) -> JsonElement?,
): JsonArray {
    fun index(value: JsonElement?) = value?.jsonArray.orEmpty().map { it.jsonObject }.associateBy { it.holdingKey() }
    val a = index(left)
    val b = index(right)
    val old = index(base)
    val keys = (a.keys + b.keys + old.keys).sortedWith(compareBy({ it[0] }, { it[1] }, { it[2] }))
    return JsonArray(keys.map { key ->
        val l = a[key]
        val r = b[key]
        val previous = old[key]
        val here = l?.minutes()
        val there = r?.minutes()
        val prior = previous?.minutes()
        when {
            l == null && r == null -> checkNotNull(previous)
            l == null || r == null -> checkNotNull(choose(l, r, null))
            // Ignore polling timestamps and differences in the store's localized display hints.
            here == there -> r
            here == null -> checkNotNull(choose(l, r, l))
            there == null -> checkNotNull(choose(l, r, r))
            here == prior -> checkNotNull(choose(l, r, l))
            there == prior -> checkNotNull(choose(l, r, r))
            prior == null || minOf(here, there) >= prior ->
                checkNotNull(choose(l, r, if (here < there) l else r))
            else -> checkNotNull(choose(l, r, previous))
        }
    })
}

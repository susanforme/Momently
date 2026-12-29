package app.momently.media

/** User-supplied public page references. Resolving a reference never calls a network API. */
enum class GamePage(val provider: ProviderId, val label: String, private val prefix: String) {
    Steam(ProviderId.STEAM, "Steam", "https://store.steampowered.com/app/"),
    Igdb(ProviderId.IGDB, "IGDB", "https://www.igdb.com/games/"),
    SteamGridDb(ProviderId.STEAMGRIDDB, "SteamGridDB", "https://www.steamgriddb.com/game/");

    fun resolve(input: String): MetadataCandidate? {
        val text = input.trim()
        val suffix = if (text.startsWith(prefix)) text.removePrefix(prefix).removeSuffix("/") else text
        val id = if (this == Steam && text.startsWith(prefix) && '/' in suffix) {
            if (!suffix.substringAfter('/').matches(Regex("[A-Za-z0-9_-]{1,160}"))) return null
            suffix.substringBefore('/')
        } else suffix
        if (this == Igdb) {
            if (id.length !in 1..160 || !id.matches(Regex("[a-z0-9][a-z0-9-]*"))) return null
        } else if (id.toUIntOrNull()?.takeIf { it > 0u }?.toString() != id) return null
        return MetadataCandidate(provider, id, "$label · $id", "", "und", prefix + id)
    }

    companion object {
        fun forProvider(id: ProviderId) = entries.firstOrNull { it.provider == id }
    }
}

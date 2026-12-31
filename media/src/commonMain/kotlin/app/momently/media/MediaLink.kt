package app.momently.media

/** A pasted address is never fetched. Only this typed identity may reach a provider adapter. */
data class MediaLink(val kind: MediaKind, val provider: ProviderId, val id: String) {
    companion object {
        private val number = Regex("[1-9][0-9]{0,17}")
        private val recordingId = Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
        private val scheme = Regex("""(?:^|\s)[A-Za-z][A-Za-z0-9+.-]*:(?=\S*[/#?=])""")
        private val unsafeScheme = Regex("""(?:^|\s)(?:javascript|data|file|mailto|https?|ftp|steam|vbscript|tel|sms|magnet|urn)\s*:""",
            RegexOption.IGNORE_CASE)
        private val domain = Regex("""[\p{L}0-9-][.。．｡](?:[\p{L}]{2,63}|xn--[A-Za-z0-9-]+)(?:[^\p{L}0-9-]|$)""")
        private val ipv4 = Regex("""(?:[0-9]{1,3}\.){3}[0-9]{1,3}""")
        private val encoded = Regex("%[0-9a-fA-F]{2}")

        /** Refuse unsupported and malformed links rather than sending them as search text. */
        fun looksLikeLink(input: String): Boolean {
            val text = input.trim()
            return "://" in text || "//" in text || ":/" in text || '\\' in text || '@' in text ||
                "::" in text || scheme.containsMatchIn(text) || unsafeScheme.containsMatchIn(text) ||
                domain.containsMatchIn(text) || ipv4.containsMatchIn(text) || encoded.containsMatchIn(text)
        }

        fun parse(input: String): MediaLink? {
            val text = input.trim()
            if (text.length > 4096 || text.take(8).lowercase() != "https://") return null
            if (text.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
            // Drop all tracking, sharing and fragment parameters before inspecting the exact page path.
            val address = text.drop(8).substringBefore('#').substringBefore('?')
            val host = address.substringBefore('/')
            if (host.any { it.code > 127 }) return null
            val path = address.substringAfter('/', "").removeSuffix("/").split('/')
            if (path.size !in 2..3) return null
            val section = path[0]
            val key = path[1]
            val suffix = path.getOrNull(2)
            if (suffix != null && !validSlug(suffix)) return null
            return when (host.lowercase()) {
                "store.steampowered.com" -> {
                    if (section != "app" || !number.matches(key) || key.toUIntOrNull() == null) return null
                    MediaLink(MediaKind.GAME, ProviderId.STEAM, key)
                }
                "www.themoviedb.org", "themoviedb.org" -> {
                    val kind = when (section) {
                        "movie" -> MediaKind.MOVIE
                        "tv" -> MediaKind.SERIES
                        else -> return null
                    }
                    val id = key.substringBefore('-')
                    if (suffix != null || !number.matches(id)) return null
                    if (key != id && !validSlug(key.substringAfter('-'))) return null
                    MediaLink(kind, ProviderId.TMDB, id)
                }
                "www.tvmaze.com", "tvmaze.com" -> {
                    if (section != "shows" || !number.matches(key)) return null
                    MediaLink(MediaKind.SERIES, ProviderId.TVMAZE, key)
                }
                "musicbrainz.org", "www.musicbrainz.org" -> {
                    val id = key.lowercase()
                    if (section != "recording" || suffix != null || !recordingId.matches(id)) return null
                    MediaLink(MediaKind.MUSIC, ProviderId.MUSICBRAINZ, id)
                }
                else -> null
            }
        }

        private fun validSlug(value: String) =
            value.length in 1..256 && value.all { it.isLetterOrDigit() || it == '_' || it == '-' }
    }
}

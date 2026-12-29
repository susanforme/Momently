package app.momently.media

import kotlinx.coroutines.flow.Flow

const val SEARCH_HISTORY_LIMIT = 15

data class SearchHistory(val enabled: Boolean, val terms: List<String>) {
    fun suggestions(query: String): List<String> {
        val part = normalizeSpaces(query)
        return terms.filter { it.contains(part, ignoreCase = true) }
    }
}

/** Device-local preferences and queries. Never export or synchronize them. */
interface SearchHistoryStore {
    val history: Flow<SearchHistory>
    suspend fun setEnabled(enabled: Boolean)
    /** Called only on explicit confirmation or when opening a hit. False means nothing was recorded. */
    suspend fun record(query: String): Boolean
    suspend fun remove(term: String)
    suspend fun clear()
}

private val spaces = Regex(" +")
private fun normalizeSpaces(query: String) = query.trim().replace(spaces, " ")

private val sensitiveWords = setOf(
    "authorization", "bearer", "basic", "password", "passwd", "passphrase", "secret", "token",
    "accesstoken", "refreshtoken", "apikey", "clientsecret", "api", "cookie", "sessionid",
    "http", "https", "ftp", "www", "localhost", "ssh", "oauth", "auth",
)

/** Conservative allowlist for persistence only. Search itself still accepts arbitrary literal text. */
fun safeHistoryTerm(query: String): String? {
    if (query.length !in 1..80 || query.any { !it.isLetterOrDigit() && it !in " -'’()&!，、（）《》「」・" }) return null
    val term = normalizeSpaces(query)
    if (term.none { it.isLetterOrDigit() }) return null
    if (listOf("密码", "密钥", "口令", "令牌", "凭据").any { it in term }) return null
    for (word in term.lowercase().split(' ', '-', '(', ')', '&', '!', '’', '\'')) {
        if (word in sensitiveWords) return null
    }
    // Reject opaque tokens, long numbers and mixed credentials, including hyphenated IDs.
    for (part in term.split(' ')) {
        val ascii = part.filter { it.code < 128 && it.isLetterOrDigit() }
        if (ascii.length >= 24 || ascii.count { it.isDigit() } >= 7 ||
            (ascii.length >= 12 && ascii.any { it.isDigit() })) return null
    }
    return term
}

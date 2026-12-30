package app.momently.data

import app.momently.media.MediaHit
import app.momently.media.MediaKind
import app.momently.media.ProgressFilter
import app.momently.media.SearchFilter
import app.momently.media.SearchPage
import app.momently.media.SearchStatus
import app.momently.media.compareSearchOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A field boundary is not a searchable character. Fold the same ASCII range as SQLite NOCASE. */
internal fun String.searchFold(): String {
    val first = indexOfFirst { it in 'A'..'Z' }
    if (first < 0) return this
    val chars = toCharArray()
    for (i in first until length) if (chars[i] in 'A'..'Z') chars[i] = chars[i].lowercaseChar()
    return chars.concatToString()
}

internal class SearchDocument(
    val hit: MediaHit,
    val text: String,
    val tags: Set<String>,
    val days: String?,
    val year: Int?,
    val status: String,
    val resume: Boolean,
    val total: Long?,
) {
    val musicProfile = hit.kind == MediaKind.MUSIC &&
        (hit.id.startsWith("album:") || hit.id.startsWith("artist:"))

    fun matches(filter: SearchFilter, from: String?, to: String?): Boolean = with(filter) {
        if (kinds.isNotEmpty() && hit.kind !in kinds) return false
        if (loggableOnly && hit.kind == MediaKind.MUSIC && hit.id.startsWith("artist:")) return false
        if (favoritesOnly && !hit.favorite) return false
        if (minRating != null || maxRating != null) {
            val score = hit.rating ?: return false
            if (score !in (minRating ?: 0)..(maxRating ?: 20)) return false
        }
        if (fromYear != null || toYear != null) {
            if (year == null || year !in (fromYear ?: 1)..(toYear ?: 9999)) return false
        }
        if (!this@SearchDocument.tags.containsAll(tags)) return false
        if (statuses.isNotEmpty() && statuses.none {
                it.name == status || resume && it == SearchStatus.SERIES_PROGRESS
            }) return false
        val watched = hit.watchedEpisodes ?: 0L
        when (progress) {
            ProgressFilter.ACTIVE -> if (!resume && status != "GAME_PLAYING" &&
                !(status == "SERIES_STARTED" && (total == null || watched < total))) return false
            ProgressFilter.FINISHED -> if (status != "MOVIE_WATCHED" && status != "GAME_COMPLETED" &&
                status != "MUSIC_LISTENED" && !(watched > 0 && watched == total)) return false
            null -> Unit
        }
        if (from != null || to != null) {
            if (days == null || days.splitToSequence(',').none {
                    (from == null || it >= from) && (to == null || it <= to)
                }) return false
        }
        true
    }
}

// Kotlin/Native lacks the JVM primitive-array binarySearch overloads.
// Return the first non-smaller position in [start, end), including end for a miss.
private inline fun lowerBound(start: Int, end: Int, smaller: (Int) -> Boolean): Int {
    var lo = start
    var hi = end
    while (lo < hi) {
        val mid = lo + (hi - lo) / 2
        if (smaller(mid)) lo = mid + 1 else hi = mid
    }
    return lo
}

// Each lexicon leaf maps packed 1–3 character keys to sorted document ordinals.
// There is no dependency on an optional SQLite tokenizer and no second on-disk copy of personal notes.
private class Posting {
    var size = 0
        private set
    var rows = IntArray(1)
        private set

    fun append(row: Int) {
        if (size > 0 && rows[size - 1] == row) return
        if (size == rows.size) rows = rows.copyOf(size * 2)
        rows[size++] = row
    }

    fun startAt(min: Int) = lowerBound(0, size) { rows[it] < min }
}

private class Lexicon(entries: Map<Long, Posting>) {
    private val keys = entries.keys.toLongArray().apply { sort() }
    private val postings = Array(keys.size) { entries.getValue(keys[it]) }
    private val maxima = LongArray((keys.size + 63) / 64) { keys[minOf(it * 64 + 63, keys.lastIndex)] }
    val arrayBytes get() = (keys.size + maxima.size) * 8L + postings.sumOf { it.rows.size.toLong() * 4 }

    operator fun get(key: Long): Posting? {
        val page = lowerBound(0, maxima.size) { maxima[it] < key }
        if (page == maxima.size) return null
        val start = page * 64
        val slot = lowerBound(start, minOf(start + 64, keys.size)) { keys[it] < key }
        return if (keys.getOrNull(slot) == key) postings[slot] else null
    }
}

/** Encode a gram without allocating a substring. The upper byte distinguishes exact local IDs. */
private fun String.gram(offset: Int, length: Int): Long {
    var key = length.toLong()
    for (n in offset until offset + length) key = (key shl 16) or this[n].code.toLong()
    return key
}
private fun String.identity() = Long.MIN_VALUE or (hashCode().toLong() and 0xffff_ffffL)

internal class PostingIndex private constructor(
    private val docs: List<SearchDocument>, private val terms: Lexicon,
) {
    val arrayBytes get() = terms.arrayBytes
    val textUnits get() = docs.sumOf { it.text.length.toLong() }

    companion object {
        suspend fun build(docs: List<SearchDocument>): PostingIndex {
            val context = currentCoroutineContext()
            val entries = mutableMapOf<Long, Posting>()
            docs.forEachIndexed { row, doc ->
                if (row % 256 == 0) context.ensureActive()
                val id = doc.hit.id.searchFold()
                entries.getOrPut(id.identity()) { Posting() }.append(row)
                if (doc.musicProfile) entries.getOrPut(id.substringAfter(':').identity()) { Posting() }.append(row)
                val text = doc.text
                var run = 0
                for (end in text.indices) {
                    if (text[end] == '\n') { run = 0; continue }
                    run = minOf(run + 1, 3)
                    for (length in 1..run) {
                        val key = text.gram(end - length + 1, length)
                        entries.getOrPut(key) { Posting() }.append(row)
                    }
                }
            }
            return PostingIndex(docs, Lexicon(entries))
        }
    }

    // Start at the prefix, then prefer the rarest trigram. Every candidate is rechecked literally.
    private fun candidates(term: String): Posting? {
        val width = minOf(3, term.length)
        var shortest = terms[term.gram(0, width)] ?: return null
        for (i in 1..term.length - width) {
            val next = terms[term.gram(i, width)] ?: return null
            if (next.size < shortest.size) shortest = next
        }
        return shortest
    }

    private fun after(hit: MediaHit): Int {
        val i = docs.binarySearch { it.hit.compareSearchOrder(hit) }
        return if (i < 0) i.inv() else i + 1
    }

    suspend fun page(term: String, filter: SearchFilter, limit: Int, cursor: MediaHit?): SearchPage {
        val from = filter.activityFrom?.toString()
        val to = filter.activityTo?.toString()
        val start = cursor?.let(::after) ?: 0
        val exact = if (term.isEmpty()) null else terms[term.identity()]
        val list = if (term.isEmpty()) null else candidates(term)
        var x = exact?.startAt(start) ?: 0
        var p = list?.startAt(start) ?: start
        val hits = mutableListOf<MediaHit>()
        val context = currentCoroutineContext()
        while (true) {
            if ((p + x) % 256 == 0) context.ensureActive()
            val exactId = if (exact != null && x < exact.size) exact.rows[x] else Int.MAX_VALUE
            val candidate = when {
                term.isEmpty() && p < docs.size -> p
                list != null && p < list.size -> list.rows[p]
                else -> Int.MAX_VALUE
            }
            val row = minOf(exactId, candidate)
            if (row == Int.MAX_VALUE) break
            if (exactId == row) x++
            if (candidate == row) p++
            val doc = docs[row]
            if (term.isNotEmpty() && !doc.text.contains(term)) {
                if (exactId != row) continue
                val id = doc.hit.id.searchFold()
                if (id != term && !(doc.musicProfile && id.substringAfter(':') == term)) continue
            }
            if (!doc.matches(filter, from, to)) continue
            if (hits.size == limit) return SearchPage(hits, true)
            hits.add(doc.hit)
        }
        return SearchPage(hits, false)
    }
}

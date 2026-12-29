package app.momently.data

import app.momently.db.MomentlyDatabase
import app.momently.media.MAX_BACKUP_BYTES
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Drop the entire free-text field on a match. Keep ordinary titles like AC/DC and A / B.
private val privateValue = Regex(
    """(?:://|file:[\\/]|[a-z]:[\\/]|\\\\|(?:^|[\s=:;,|"'\x60(\[{<（【「《：])(?:~|\.\.?)?[\\/]\S""" +
        """|(?:api[_-]?key|access[_-]?token|token|password|authorization)\s*[:=]|bearer\s+)""",
    RegexOption.IGNORE_CASE,
)

private fun String.portableText(): String = if (privateValue.containsMatchIn(this)) "" else this

// Quoting alone does not disable formula evaluation in spreadsheet applications.
internal fun csvCell(text: String): String {
    val first = text.firstOrNull { !it.isWhitespace() && !it.isISOControl() && it.category != CharCategory.FORMAT }
    val protect = first != null && first in "=+-@＝＋－＠" || text.firstOrNull() in listOf('\r', '\n', '\t')
    val value = text.replace("\u0000", "\uFFFD").replace("\"", "\"\"")
    return if (protect) "\"'$value\"" else "\"$value\""
}

internal suspend fun MomentlyDatabase.exportCsvSummary(): String = withContext(Dispatchers.IO) {
    val (entries, labels) = transactionWithResult {
        csvQueries.csvSummaries().executeAsList() to managementQueries.backupTags().executeAsList()
    }
    val tags = labels.groupBy({ it.media_kind to it.media_id }, { it.tag.portableText() })
    val csv = StringBuilder("\uFEFF")
    fun row(vararg cells: String?) {
        cells.forEachIndexed { index, value ->
            if (index > 0) csv.append(',')
            csv.append(csvCell(value.orEmpty()))
        }
        csv.append("\r\n")
        require(csv.length <= MAX_BACKUP_BYTES)
    }
    row("type", "title", "movie_year", "platform", "edition", "artist", "album", "status",
        "rating_out_of_10", "favorite", "game_minutes", "event_count", "latest_event_date", "tags")
    for (item in entries) with(item) {
        val names = tags[kind to owner].orEmpty().filter { it.isNotEmpty() }
        row(kind, title.portableText(), movie_year?.toString(), platform.portableText(), edition.portableText(),
            artist.portableText(), album.portableText(), status,
            rating?.let { if (it % 2L == 0L) (it / 2).toString() else (it / 2.0).toString() },
            (favorite == 1L).toString(), minutes?.toString(), events.toString(), latest, Json.encodeToString(names))
    }
    csv.toString().also { require(it.encodeToByteArray().size <= MAX_BACKUP_BYTES) }
}

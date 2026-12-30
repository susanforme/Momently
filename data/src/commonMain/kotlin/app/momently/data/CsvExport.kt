package app.momently.data

import app.momently.db.MomentlyDatabase
import app.momently.media.MAX_BACKUP_BYTES
import app.momently.media.MediaKind
import app.momently.media.SpreadsheetRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Quoting alone does not disable formula evaluation in spreadsheet applications.
internal fun csvCell(text: String): String {
    val first = text.firstOrNull { !it.isWhitespace() && !it.isISOControl() && it.category != CharCategory.FORMAT }
    val protect = first != null && first in "=+-@＝＋－＠" || text.firstOrNull() in listOf('\r', '\n', '\t')
    val value = text.replace("\u0000", "\uFFFD").replace("\"", "\"\"")
    return if (protect) "\"'$value\"" else "\"$value\""
}

internal suspend fun MomentlyDatabase.spreadsheetRows(): List<SpreadsheetRow> = withContext(Dispatchers.IO) {
    val (entries, labels) = transactionWithResult {
        csvQueries.csvSummaries().executeAsList() to managementQueries.backupTags().executeAsList()
    }
    val tags = labels.groupBy({ it.media_kind to it.media_id }, { it.tag })
    entries.map {
        with(it) {
            SpreadsheetRow(
                MediaKind.valueOf(kind), title, favorite == 1L, events, tags[kind to owner].orEmpty(),
                movie_year, platform, edition, artist, album, status, rating, minutes, latest,
            )
        }
    }
}

internal suspend fun MomentlyDatabase.exportCsvSummary(): String = withContext(Dispatchers.IO) {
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
    for (item in spreadsheetRows()) with(item) {
        row(kind.name, title, year?.toString(), platform, edition, artist, album, status,
            score, favorite.toString(), minutes?.toString(), events.toString(), latest, Json.encodeToString(tags))
    }
    csv.toString().also { require(it.encodeToByteArray().size <= MAX_BACKUP_BYTES) }
}

package app.momently.media

// Drop the entire free-text field on a match. Keep ordinary titles like AC/DC and A / B.
private val privateValue = Regex(
    """(?:://|file:[\\/]|[a-z]:[\\/]|\\\\|(?:^|[\s=:;,|"'\x60(\[{<（【「《：])(?:~|\.\.?)?[\\/]\S""" +
        """|(?:api[_-]?key|access[_-]?token|token|password|authorization)\s*[:=]|bearer\s+)""",
    RegexOption.IGNORE_CASE,
)

private fun String.portableText(): String = if (privateValue.containsMatchIn(this)) "" else this

/** Explicit spreadsheet allow-list shared by XLSX and CSV. Never include local or remote identifiers. */
class SpreadsheetRow(
    val kind: MediaKind,
    title: String,
    val favorite: Boolean,
    val events: Long,
    tags: List<String>,
    val year: Long? = null,
    platform: String = "",
    edition: String = "",
    artist: String = "",
    album: String = "",
    status: String = "",
    val rating: Long? = null,
    val minutes: Long? = null,
    latest: String? = null,
) {
    val title = title.portableText()
    val platform = platform.portableText()
    val edition = edition.portableText()
    val artist = artist.portableText()
    val album = album.portableText()
    val status = status.portableText()
    val latest = latest?.portableText()
    val tags = tags.map { it.portableText() }.filter(String::isNotEmpty)
    val score = rating?.let { if (it % 2L == 0L) (it / 2).toString() else (it / 2.0).toString() }
}

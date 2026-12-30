package app.momently.media

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val SHEET = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val PACKAGE = "http://schemas.openxmlformats.org/package/2006"
private const val CONTENT = "application/vnd.openxmlformats-officedocument.spreadsheetml"

private val sheets = linkedMapOf(
    MediaKind.GAME to "Games",
    MediaKind.MOVIE to "Movies",
    MediaKind.SERIES to "Series",
    MediaKind.MUSIC to "Music",
)

/** Four filterable worksheets, generated from a single local snapshot without any temporary files. */
suspend fun LibraryBackup.exportXlsx(): ByteArray = withContext(Dispatchers.Default) {
    val groups = exportSpreadsheetRows().groupBy { it.kind }
    val zip = WorkbookArchive()
    zip.part("[Content_Types].xml") { emit ->
        emit("""<Types xmlns="$PACKAGE/content-types">
            <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
            <Default Extension="xml" ContentType="application/xml"/>
            <Override PartName="/xl/workbook.xml" ContentType="$CONTENT.sheet.main+xml"/>
            <Override PartName="/xl/styles.xml" ContentType="$CONTENT.styles+xml"/>""")
        for (id in 1..sheets.size) {
            emit("""<Override PartName="/xl/worksheets/sheet$id.xml" ContentType="$CONTENT.worksheet+xml"/>""")
        }
        emit("</Types>")
    }
    zip.part("_rels/.rels") { emit ->
        emit("""<Relationships xmlns="$PACKAGE/relationships">
            <Relationship Id="office" Type="$REL/officeDocument" Target="xl/workbook.xml"/>
            </Relationships>""")
    }
    zip.part("xl/workbook.xml") { emit ->
        emit("""<workbook xmlns="$SHEET" xmlns:r="$REL"><bookViews><workbookView/></bookViews><sheets>""")
        sheets.values.forEachIndexed { i, name ->
            emit("""<sheet name="$name" sheetId="${i + 1}" r:id="sheet${i + 1}"/>""")
        }
        emit("</sheets></workbook>")
    }
    zip.part("xl/_rels/workbook.xml.rels") { emit ->
        emit("""<Relationships xmlns="$PACKAGE/relationships">
            <Relationship Id="styles" Type="$REL/styles" Target="styles.xml"/>""")
        for (id in 1..sheets.size) {
            emit("""<Relationship Id="sheet$id" Type="$REL/worksheet" Target="worksheets/sheet$id.xml"/>""")
        }
        emit("</Relationships>")
    }
    zip.part("xl/styles.xml") { emit ->
        emit("""<styleSheet xmlns="$SHEET">
            <fonts count="2"><font><sz val="11"/></font><font><b/><color rgb="FFFFFFFF"/><sz val="11"/></font></fonts>
            <fills count="3">
                <fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill>
                <fill><patternFill patternType="solid"><fgColor rgb="FF262832"/></patternFill></fill>
            </fills>
            <borders count="1"><border/></borders>
            <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
            <cellXfs count="2">
                <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
                <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/>
            </cellXfs>
            <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
            </styleSheet>""")
    }
    sheets.keys.forEachIndexed { i, kind ->
        zip.part("xl/worksheets/sheet${i + 1}.xml") { emit ->
            val rows = groups[kind].orEmpty()
            require(rows.size < 1_048_576)
            val columns = columns(kind)
            val range = "A1:${'A' + columns.lastIndex}${rows.size + 1}"
            emit("""<worksheet xmlns="$SHEET"><dimension ref="$range"/>
                <sheetViews><sheetView workbookViewId="0">
                <pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/>
                </sheetView></sheetViews><cols>""")
            columns.forEachIndexed { index, column ->
                emit("""<col min="${index + 1}" max="${index + 1}" width="${column.width}" customWidth="1"/>""")
            }
            emit("</cols><sheetData>")
            emit(columns.row(1, null))
            rows.forEachIndexed { index, row ->
                ensureActive()
                emit(columns.row(index + 2, row))
            }
            emit("""</sheetData><autoFilter ref="$range"/></worksheet>""")
        }
    }
    zip.finish()
}

private class Column(val name: String, val width: Int, val value: SpreadsheetRow.() -> Any?)

private fun columns(kind: MediaKind): List<Column> = buildList {
    add(Column("title", 38) { title })
    when (kind) {
        MediaKind.GAME -> {
            add(Column("platform", 18) { platform })
            add(Column("edition", 22) { edition })
            add(Column("game_minutes", 18) { minutes })
        }
        MediaKind.MOVIE -> add(Column("movie_year", 16) { year })
        MediaKind.SERIES -> Unit
        MediaKind.MUSIC -> {
            add(Column("artist", 26) { artist })
            add(Column("album", 28) { album })
        }
    }
    add(Column("status", 20) { status })
    add(Column("rating_out_of_10", 22) { rating?.let { it / 2.0 } })
    add(Column("favorite", 14) { favorite })
    add(Column("event_count", 18) { events })
    add(Column("latest_event_date", 23) { latest })
    add(Column("tags", 34) { tags.joinToString(" · ") })
}

private fun List<Column>.row(number: Int, row: SpreadsheetRow?): String = buildString {
    append("""<row r="$number">""")
    this@row.forEachIndexed { index, column ->
        val value = if (row == null) column.name else column.value(row) ?: return@forEachIndexed
        append("""<c r="${'A' + index}$number" """)
        if (row == null) append("""s="1" """)
        when (value) {
            is Boolean -> append("""t="b"><v>${if (value) 1 else 0}</v>""")
            is Number -> append("""t="n"><v>$value</v>""")
            is String -> {
                // Explicit text, never a formula or URL relationship, even for values beginning with '='.
                append("""t="inlineStr"><is><t xml:space="preserve">""")
                appendText(value)
                append("</t></is>")
            }
            else -> error("Unsupported cell type")
        }
        append("</c>")
    }
    append("</row>")
}

// Excel treats literal _xHHHH_ sequences as escaped code units. Protect their first underscore.
private val escapeToken = Regex("_[xX][0-9A-Fa-f]{4}_")

private fun StringBuilder.appendText(value: String) {
    require(value.length <= 32_767)
    value.forEachIndexed { index, c ->
        when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '_' -> append(if (escapeToken.matchesAt(value, index)) "_x005F_" else "_")
            '\r' -> append("&#13;")
            '\t', '\n' -> append(c)
            in '\u0000'..'\u001f', '\ufffe', '\uffff' -> append('\ufffd')
            else -> append(c)
        }
    }
}

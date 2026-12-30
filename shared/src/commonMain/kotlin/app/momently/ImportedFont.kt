package app.momently

import androidx.compose.ui.text.font.FontFamily

/** Load a standalone OpenType face synchronously. Call off the UI thread before replacing the saved font. */
internal fun importedFontFamily(bytes: ByteArray): FontFamily {
    require(bytes.size in 12..MAX_FONT_BYTES && bytes.size % 4 == 0)
    bytes.validateSfnt()
    return decodeImportedFont(bytes)
}

internal expect fun decodeImportedFont(bytes: ByteArray): FontFamily

private const val TRUETYPE = 0x00010000
private const val OPENTYPE_CFF = 0x4F54544F // OTTO
private const val HEAD_MAGIC = 0x5F0F3CF5

private fun ByteArray.u16(index: Int): Int =
    ((this[index].toInt() and 255) shl 8) or (this[index + 1].toInt() and 255)

private fun ByteArray.word(index: Int): Int = (u16(index) shl 16) or u16(index + 2)

private class Table(val offset: Int, val size: Int, val checksum: Int)

// OpenType table directory and checksums: https://learn.microsoft.com/typography/opentype/spec/otff
// Check disjoint ranges first. Otherwise overlapping records could repeatedly checksum the same large table.
private fun ByteArray.validateSfnt() {
    val signature = word(0)
    require(signature == TRUETYPE || signature == OPENTYPE_CFF)
    val count = u16(4)
    val directoryEnd = 12 + count * 16
    require(count in 1..4095 && directoryEnd <= size)
    val tables = mutableMapOf<String, Table>()
    for (i in 12 until directoryEnd step 16) {
        for (j in i until i + 4) require(this[j].toInt() in 32..126)
        val tag = decodeToString(i, i + 4)
        val offset = word(i + 8)
        val length = word(i + 12)
        require(offset in directoryEnd..size && offset % 4 == 0 && length in 0..(size - offset))
        require(tables.put(tag, Table(offset, length, word(i + 4))) == null)
    }

    fun table(tag: String, minimum: Int): Table = requireNotNull(tables[tag]?.takeIf { it.size >= minimum })
    val head = table("head", 54).offset
    require(word(head + 12) == HEAD_MAGIC && u16(head + 18) in 16..16384)
    val glyphs = u16(table("maxp", 6).offset + 4)
    val metrics = u16(table("hhea", 36).offset + 34)
    require(metrics in 1..glyphs)
    table("hmtx", 4 * metrics + 2 * (glyphs - metrics))
    val cmap = table("cmap", 12)
    require(u16(cmap.offset) == 0 && u16(cmap.offset + 2) in 1..((cmap.size - 4) / 8))
    val name = table("name", 6)
    require(u16(name.offset + 2) in 1..((name.size - 6) / 12))
    if (signature == TRUETYPE) {
        val width = when (u16(head + 50)) {
            0 -> 2
            1 -> 4
            else -> throw IllegalArgumentException("Invalid glyph offset format")
        }
        val loca = table("loca", (glyphs + 1) * width)
        val glyf = table("glyf", 1)
        var previous = 0
        for (n in 0..glyphs) {
            val address = loca.offset + n * width
            val next = if (width == 2) u16(address) * 2 else word(address)
            require(next in previous..glyf.size)
            previous = next
        }
    } else {
        require(("CFF " in tables) != ("CFF2" in tables))
        val version = if ("CFF " in tables) 1 else 2
        val cff = table(if (version == 1) "CFF " else "CFF2", 4)
        require(this[cff.offset].toInt() == version)
    }

    var sum = 0
    for (i in 0 until directoryEnd step 4) sum += word(i)
    var end = directoryEnd
    for (entry in tables.values.filter { it.size > 0 }.sortedBy { it.offset }) {
        require(entry.offset >= end)
        for (i in end until entry.offset) require(this[i].toInt() == 0)
        val last = entry.offset + entry.size
        end = (last + 3) and -4
        for (i in last until end) require(this[i].toInt() == 0)
        var checksum = 0
        for (i in entry.offset until end step 4) checksum += word(i)
        sum += checksum
        // The head table's own checksum is computed with checkSumAdjustment set to zero.
        if (entry.offset == head) checksum -= word(head + 8)
        require(checksum == entry.checksum)
    }
    require(end == size && sum == 0xB1B0AFBA.toInt())
}

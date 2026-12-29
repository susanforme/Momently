package app.momently.media

/** Check the encoded dimensions before allocating native bitmap memory. */
fun inspectArtwork(bytes: ByteArray, source: ArtworkSource = ArtworkSource.FILE, url: String? = null): Artwork {
    require(bytes.size in 24..MAX_ARTWORK_BYTES)
    fun octet(offset: Int) = bytes[offset].toInt() and 0xff
    fun short(offset: Int) = (octet(offset) shl 8) or octet(offset + 1)
    fun int(offset: Int) = (short(offset) shl 16) or short(offset + 2)
    fun checked(width: Int, height: Int): Artwork {
        require(width in 1..4096 && height in 1..4096 && width.toLong() * height <= 8_000_000)
        return Artwork(source, url, width, height, bytes)
    }
    if (int(0) == 0x89504e47.toInt() && int(4) == 0x0d0a1a0a) {
        require(int(8) == 13 && int(12) == 0x49484452)
        return checked(int(16), int(20))
    }

    // JPEG segments start with a marker followed by a big-endian length including the length field.
    require(short(0) == 0xffd8)
    var cursor = 2
    while (cursor < bytes.size) {
        require(octet(cursor) == 0xff)
        while (cursor < bytes.size && octet(cursor) == 0xff) cursor++
        require(cursor + 3 <= bytes.size)
        val marker = octet(cursor++)
        require(marker != 0xda && marker != 0xd9)
        val length = short(cursor)
        require(length >= 2 && cursor + length <= bytes.size)
        if (marker in 0xc0..0xc2) {
            require(length >= 8)
            return checked(short(cursor + 5), short(cursor + 3))
        }
        cursor += length
    }
    throw IllegalArgumentException("Missing JPEG dimensions")
}

package app.momently.media

/** Small, bounded ZIP writer for the fixed set of UTF-8 XML parts in one XLSX file.
 * STORE avoids a platform compression dependency. The size limit also excludes ZIP64.
 */
internal class WorkbookArchive {
    private var bytes = ByteArray(8192)
    private var size = 0
    private val parts = mutableListOf<Pair<Int, ByteArray>>()

    private fun reserve(count: Int) {
        require(count <= MAX_BACKUP_BYTES - size)
        if (size + count > bytes.size) {
            bytes = bytes.copyOf(maxOf(size + count, bytes.size * 2).coerceAtMost(MAX_BACKUP_BYTES))
        }
    }

    private fun short(value: Int) {
        reserve(2)
        bytes[size++] = value.toByte()
        bytes[size++] = (value ushr 8).toByte()
    }

    private fun int(value: Int) {
        short(value)
        short(value ushr 16)
    }

    private fun append(value: ByteArray) {
        reserve(value.size)
        value.copyInto(bytes, size)
        size += value.size
    }

    fun part(path: String, write: (emit: (String) -> Unit) -> Unit) {
        val name = path.encodeToByteArray()
        val offset = size
        parts += offset to name
        int(0x04034b50)
        short(20)
        short(0x800) // UTF-8
        short(0) // STORE
        short(0)
        short(33) // 1980-01-01, deterministic DOS timestamp
        int(0)
        int(0)
        int(0)
        short(name.size)
        short(0)
        append(name)
        val start = size
        var crc = -1
        write { xml ->
            val chunk = xml.encodeToByteArray()
            append(chunk)
            for (byte in chunk) {
                crc = (crc ushr 8) xor crcTable[(crc xor byte.toInt()) and 255]
            }
        }
        val end = size
        size = offset + 14
        int(crc.inv())
        int(end - start)
        int(end - start)
        size = end
    }

    fun finish(): ByteArray {
        val directory = size
        for ((offset, name) in parts) {
            int(0x02014b50)
            short(20)
            // Reuse the exact version, flags, CRC, sizes and name lengths of the local header.
            append(bytes.copyOfRange(offset + 4, offset + 30))
            short(0)
            short(0)
            short(0)
            int(0)
            int(offset)
            append(name)
        }
        val length = size - directory
        int(0x06054b50)
        short(0)
        short(0)
        short(parts.size)
        short(parts.size)
        int(length)
        int(directory)
        short(0)
        return bytes.copyOf(size)
    }

    private companion object {
        val crcTable = IntArray(256) { value ->
            var n = value
            repeat(8) { n = (n ushr 1) xor if (n and 1 == 1) 0xedb88320.toInt() else 0 }
            n
        }
    }
}

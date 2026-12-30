package app.momently.data

import okio.Buffer

/** Read only the deterministic STORE subset produced here. Never extract caller-supplied paths. */
interface ArchiveInput : AutoCloseable {
    /** Fill the buffer or throw on premature EOF. */
    fun readFully(bytes: ByteArray)
    fun exhausted(): Boolean
}

private val crcTable = IntArray(256) { value ->
    var n = value
    repeat(8) { n = (n ushr 1) xor if (n and 1 == 1) 0xedb88320.toInt() else 0 }
    n
}

private fun ByteArray.crc(): Int {
    var crc = -1
    for (byte in this) crc = (crc ushr 8) xor crcTable[(crc xor byte.toInt()) and 255]
    return crc.inv()
}

// Generate the same directory on both paths. Reading compares it byte-for-byte, including
// offsets and the end marker, so truncated files, hidden extra entries and ZIP64 fail closed.
internal class ArchiveZip {
    private val directory = Buffer()
    private val names = mutableSetOf<String>()
    private var offset = 0L

    private fun header(path: String, bytes: ByteArray): ByteArray {
        val name = path.encodeToByteArray()
        require(name.size in 1..1024 && names.size < 60_000 && names.add(path.lowercase()))
        require(path.split('/').all { it.isNotBlank() && it != "." && it != ".." && '\\' !in it && ':' !in it })
        val start = offset
        offset += 30 + name.size + bytes.size
        require(offset + directory.size + 46 + name.size + 22 < 0xffffffffL)
        val common = Buffer().writeShortLe(20).writeShortLe(0x800).writeShortLe(0)
            .writeShortLe(0).writeShortLe(33).writeIntLe(bytes.crc())
            .writeIntLe(bytes.size).writeIntLe(bytes.size).writeShortLe(name.size).writeShortLe(0).readByteArray()
        directory.writeIntLe(0x02014b50).writeShortLe(20).write(common)
            .writeShortLe(0).writeShortLe(0).writeShortLe(0).writeIntLe(0).writeIntLe(start.toInt()).write(name)
        return Buffer().writeIntLe(0x04034b50).write(common).write(name).readByteArray()
    }

    fun write(path: String, bytes: ByteArray, emit: (ByteArray) -> Unit) {
        emit(header(path, bytes))
        emit(bytes)
    }

    fun read(input: ArchiveInput, path: String, limit: Int): ByteArray {
        val head = ByteArray(30 + path.encodeToByteArray().size).also(input::readFully)
        val size = Buffer().write(head, 18, 4).readIntLe()
        require(size in 1..limit)
        val data = ByteArray(size).also(input::readFully)
        require(head.contentEquals(header(path, data)))
        return data
    }

    fun finish(): ByteArray {
        val size = directory.size
        return directory.writeIntLe(0x06054b50).writeIntLe(0)
            .writeShortLe(names.size).writeShortLe(names.size)
            .writeIntLe(size.toInt()).writeIntLe(offset.toInt()).writeShortLe(0).readByteArray()
    }
}

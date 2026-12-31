package app.momently.data

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import javax.xml.XMLConstants
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamException
import okio.ByteString.Companion.encodeUtf8

private const val PS3_EPOCH_SECONDS = 62_135_596_800L
private const val MAX_TROPHY_BYTES = 2 * 1024 * 1024
private val localProfile = Regex("[0-9]{8}")
private val trophySet = Regex("[A-Za-z0-9_-]{1,64}")

private fun ps3Bases(): List<File> {
    val home = File(System.getProperty("user.home"))
    return when {
        System.getProperty("os.name").startsWith("Windows") -> listOf(
            File(System.getenv("APPDATA") ?: File(home, "AppData/Roaming").path, "rpcs3"),
            File(home, "RPCS3"),
        )
        System.getProperty("os.name").startsWith("Mac") -> listOf(
            File(home, "Library/Application Support/rpcs3"), File(home, ".config/rpcs3"),
        )
        else -> listOf(
            File(System.getenv("XDG_CONFIG_HOME") ?: File(home, ".config").path, "rpcs3"),
            File(System.getenv("XDG_DATA_HOME") ?: File(home, ".local/share").path, "rpcs3"),
            File(home, ".var/app/net.rpcs3.RPCS3/config/rpcs3"),
            File(home, ".var/app/net.rpcs3.RPCS3/data/rpcs3"),
        )
    }
}

private fun File.directories() = if (Files.isDirectory(toPath(), NOFOLLOW_LINKS))
    listFiles().orEmpty().filter { Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) } else emptyList()

private fun profiles(base: File): List<File> = when {
    Files.isSymbolicLink(base.toPath()) -> emptyList()
    base.name == "trophy" && base.parentFile?.name?.matches(localProfile) == true -> listOf(base.parentFile)
    base.name.matches(localProfile) -> listOf(base)
    else -> {
        val home = when (base.name) {
            "home" -> base
            "dev_hdd0" -> File(base, "home")
            else -> File(base, "dev_hdd0/home")
        }
        if (Files.isSymbolicLink(home.parentFile.toPath())) emptyList()
        else home.directories().filter { it.name.matches(localProfile) }.take(64)
    }
}

private fun File.trophyBytes(): ByteArray {
    require(Files.isRegularFile(toPath(), NOFOLLOW_LINKS) && length() in 1..MAX_TROPHY_BYTES)
    return Files.newInputStream(toPath(), NOFOLLOW_LINKS).use { it.readNBytes(MAX_TROPHY_BYTES + 1) }
        .also { require(it.size in 1..MAX_TROPHY_BYTES) }
}

// RPCS3/Loader/TROPUSR.h. Table type 6 holds the unlock bit and microseconds since 0001-01-01.
private data class TrophyState(val unlocked: Boolean, val seconds: Long?)

private fun trophyStates(bytes: ByteArray): Map<Int, TrophyState> {
    val data = ByteBuffer.wrap(bytes)
    require(bytes.size >= 48 && data.getInt(0) == 0x818f54ad.toInt())
    val tables = data.getInt(8)
    require(tables in 1..32 && bytes.size >= 48 + tables * 32)
    val header = (0 until tables).map { 48 + it * 32 }.singleOrNull { data.getInt(it) == 6 }
        ?: throw IllegalArgumentException()
    val count = data.getInt(header + 12)
    val offset = data.getLong(header + 16)
    require(data.getInt(header + 4) == 96 && count in 1..5000)
    require(offset >= 48 + tables * 32 && offset <= bytes.size - 112 * count)
    return buildMap {
        repeat(count) { index ->
            val pos = offset.toInt() + 112 * index
            require(data.getInt(pos) == 6 && data.getInt(pos + 4) == 96)
            val id = data.getInt(pos + 16)
            val state = data.getInt(pos + 20)
            require(id in 0..9999 && state in 0..1 && id !in this)
            val time = data.getLong(pos + 40) / 1_000_000L - PS3_EPOCH_SECONDS
            put(id, TrophyState(state == 1, time.takeIf { state == 1 && it in 1..253402300799L }))
        }
    }
}

private fun localTrophySet(directory: File, account: String): PlatformSnapshot {
    val states = trophyStates(File(directory, "TROPUSR.DAT").trophyBytes())
    val xml = File(directory, "TROPCONF.SFM").trophyBytes().decodeToString(throwOnInvalidSequence = true)
        .removePrefix("\uFEFF").trimEnd('\u0000')
    require("<!DOCTYPE" !in xml && "<!ENTITY" !in xml)
    val parser = XMLInputFactory.newDefaultFactory().apply {
        setProperty(XMLInputFactory.SUPPORT_DTD, false)
        setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
        setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
        setXMLResolver { _, _, _, _ -> throw XMLStreamException("External reference") }
    }.createXMLStreamReader(xml.reader())
    var title = ""
    var current: PlatformAward? = null
    val rows = mutableMapOf<Int, PlatformAward>()
    try {
        var depth = 0
        while (parser.hasNext()) {
            when (parser.next()) {
                XMLStreamConstants.DTD, XMLStreamConstants.ENTITY_REFERENCE -> throw IllegalArgumentException()
                XMLStreamConstants.START_ELEMENT -> {
                    depth++
                    require(depth <= 16)
                    val tag = parser.localName
                    when {
                        depth == 1 -> require(tag == "trophyconf")
                        depth == 2 && tag == "trophy" -> {
                            val id = parser.getAttributeValue(null, "id")?.toIntOrNull() ?: throw IllegalArgumentException()
                            val state = states[id] ?: throw IllegalArgumentException()
                            require(id !in rows)
                            val tier = when (parser.getAttributeValue(null, "ttype")) {
                                "P" -> "Platinum"
                                "G" -> "Gold"
                                "S" -> "Silver"
                                "B" -> "Bronze"
                                else -> ""
                            }
                            val hidden = parser.getAttributeValue(null, "hidden")?.lowercase() !in setOf("no", "n", "false", "0")
                            current = PlatformAward(id.toString(), "#$id", state.unlocked, state.seconds,
                                hidden = hidden, tier = tier)
                        }
                        depth == 2 && (tag == "title-name" || tag == "npcommid") -> {
                            val text = parser.elementText.trim()
                            depth--
                            if (tag == "title-name") title = text.replace(Regex("\\s+"), " ").take(1024)
                            else require(text.isBlank() || directory.name.equals(text, true) ||
                                directory.name.substringBefore('_').equals(text, true))
                        }
                        depth == 3 && current != null && (tag == "name" || tag == "detail") -> {
                            val text = parser.elementText.trim().replace(Regex("\\s+"), " ")
                            depth--
                            if (text.isNotBlank()) current = if (tag == "name") current.copy(name = text.take(1024))
                                else current.copy(description = text.take(4096))
                        }
                    }
                }
                XMLStreamConstants.END_ELEMENT -> {
                    if (depth == 2 && parser.localName == "trophy") {
                        val row = requireNotNull(current)
                        rows[row.code.toInt()] = row
                        current = null
                    }
                    depth--
                }
            }
        }
    } finally { parser.close() }
    require(rows.keys == states.keys)
    return PlatformSnapshot(PlatformSource.PSN, "RPCS3", account, directory.name, title.ifBlank { directory.name },
        rows.toSortedMap().values.toList(), complete = true)
}

internal fun scanLocalPs3(root: File? = null): List<PlatformSnapshot> {
    val bases = if (root == null) ps3Bases() else listOf(root.absoluteFile)
    return buildList {
        for (profile in bases.flatMap(::profiles).distinctBy { it.absoluteFile.normalize() }) {
            if (!Files.isDirectory(profile.toPath(), NOFOLLOW_LINKS)) continue
            // Local profile numbers repeat between portable installs and are never PSN account IDs.
            val scope = profile.parentFile.absoluteFile.normalize().path.encodeUtf8().sha256().hex().take(24)
            val account = "rpc-$scope-${profile.name}"
            for (directory in File(profile, "trophy").directories().take(2000)) {
                if (!directory.name.matches(trophySet)) continue
                try {
                    add(localTrophySet(directory, account))
                } catch (_: IOException) {
                    // An incomplete or concurrently replaced directory can be retried later.
                } catch (_: XMLStreamException) {
                    // Only already-readable local definitions are supported.
                } catch (_: IllegalArgumentException) {
                    // A malformed pair must not invalidate other complete sets.
                }
            }
        }
    }
}

package app.momently

import androidx.compose.runtime.Composable
import app.momently.media.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import okio.ByteString.Companion.toByteString

/** Picker handles are short-lived. Never persist source paths, provider URIs or grants. */
class ScreenshotFile(
    val name: String,
    val steamAppId: String? = null,
    val read: suspend () -> ByteArray,
)

interface ScreenshotPicker {
    /** Null means cancellation. An empty selection contains no supported images. */
    suspend fun pickScreenshots(): List<ScreenshotFile>?

    val screenshotDrop: ScreenshotDrop? get() = null
    val steamFolderPicker: (suspend () -> List<ScreenshotFile>?)? get() = null
}

interface ScreenshotDrop {
    @Composable
    fun Area(enabled: Boolean, receive: (suspend () -> List<ScreenshotFile>) -> Unit)
}

interface ScreenshotShare {
    suspend fun shareScreenshot(bytes: ByteArray)
}

private val timestamp = Regex("""([0-9]{4})([0-9]{2})([0-9]{2})([0-9]{2})([0-9]{2})([0-9]{2})_[0-9]+""")

internal fun screenshotTimestamp(name: String): String? {
    val parts = timestamp.matchEntire(name.substringBeforeLast('.'))?.groupValues ?: return null
    if (parts[1] == "0000") return null
    val local = "${parts[1]}-${parts[2]}-${parts[3]}T${parts[4]}:${parts[5]}:${parts[6]}"
    return runCatching { LocalDateTime.parse(local) }.getOrNull()?.let { local }
}

internal data class ScreenshotChoice(
    val file: ScreenshotFile,
    val game: ScreenshotGame?,
    val checked: Boolean = true,
    val failed: Boolean = false,
    val automatic: Boolean = false,
) {
    val capturedAt = screenshotTimestamp(file.name)
}

internal fun screenshotChoices(
    files: List<ScreenshotFile>,
    games: List<ScreenshotGame>,
    fallbackGameId: String?,
): List<ScreenshotChoice> {
    val byApp = games.groupBy { it.steamAppId }
    val fallback = games.singleOrNull { it.id == fallbackGameId }
    return files.map { file ->
        // Never apply the current game filter to ambiguous or unknown Steam app IDs.
        val game = if (file.steamAppId == null) fallback else byApp[file.steamAppId]?.singleOrNull()
        ScreenshotChoice(file, game, automatic = file.steamAppId != null && game != null)
    }.sortedBy { it.game != null }
}

/** Re-read the selection on confirmation. Only visible previews retain a digest, never original bytes. */
internal suspend fun saveScreenshotChoice(
    library: ScreenshotLibrary,
    choice: ScreenshotChoice,
    games: List<ScreenshotGame>,
    previewHash: String?,
) {
    val file = choice.file
    val game = requireNotNull(choice.game)
    require(choice.checked && game in games)
    if (choice.automatic) require(games.singleOrNull { it.steamAppId == file.steamAppId } == game)
    val bytes = file.read()
    withContext(Dispatchers.Default) {
        if (previewHash != null) require(bytes.toByteString().sha256().hex() == previewHash)
        CoverDecoder().localFile(bytes)
    }
    library.add(ScreenshotDraft(
        gameId = game.id,
        fileName = file.name,
        platform = game.platform.ifBlank { null },
        edition = game.edition.ifBlank { null },
        capturedAt = choice.capturedAt,
        source = if (file.steamAppId == null) "FILE" else "STEAM",
    ), bytes)
}

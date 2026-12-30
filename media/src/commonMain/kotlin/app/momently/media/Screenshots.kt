package app.momently.media

import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.Serializable

data class ScreenshotGame(
    val id: String,
    val title: String,
    val platform: String,
    val edition: String,
    val steamAppId: String?,
)

/** The original civil date or local time, without guessing a time zone or a missing date. */
@Serializable
data class ScreenshotDraft(
    val gameId: String,
    val fileName: String,
    val platform: String? = null,
    val edition: String? = null,
    val sessionId: String? = null,
    val capturedAt: String? = null,
    val description: String = "",
    val source: String = "FILE",
) {
    val precision: String get() = when {
        capturedAt == null -> "UNKNOWN"
        capturedAt.length == 10 -> "DAY"
        capturedAt.length == 16 -> "MINUTE"
        capturedAt.length == 19 -> "SECOND"
        else -> "FRACTION"
    }

    init {
        require(gameId.isNotBlank() && sessionId?.isBlank() != true)
        require(fileName.isNotBlank() && fileName.length <= 255 && fileName !in listOf(".", ".."))
        require(fileName.none { it.isISOControl() || it in "/\\:" })
        require(source == "FILE" || source == "STEAM")
        capturedAt?.let {
            require(it.length in 10..29)
            val date = if (it.length == 10) LocalDate.parse(it) else LocalDateTime.parse(it).date
            require(date.year in 1..9999 && it.startsWith(date.toString()))
        }
    }
}

@Serializable
data class Screenshot(
    val id: String,
    val draft: ScreenshotDraft,
    val relativePath: String,
    val sha256: String,
    val byteCount: Long,
    val width: Int,
    val height: Int,
)

interface ScreenshotLibrary {
    val games: Flow<List<ScreenshotGame>>
    fun list(gameId: String? = null): Flow<List<Screenshot>>
    fun removed(): Flow<List<Screenshot>>
    suspend fun add(draft: ScreenshotDraft, bytes: ByteArray, id: String = Uuid.random().toString()): Screenshot
    suspend fun read(id: String): ByteArray?
    suspend fun thumbnail(id: String, refresh: Boolean = false, render: suspend (Artwork) -> ByteArray): Artwork?
    suspend fun reassign(
        ids: Set<String>, gameId: String, platform: String? = null, edition: String? = null, sessionId: String? = null,
    )
    suspend fun describe(id: String, description: String)
    suspend fun remove(ids: Set<String>)
    suspend fun undo(ids: Set<String>)

    /** Only already-removed associations can be purged. Shared originals survive until the last reference. */
    suspend fun purge(ids: Set<String>)
}

interface ScreenshotOwner {
    val screenshots: ScreenshotLibrary
}

val EnrichmentStore.screenshots: ScreenshotLibrary? get() = (this as? ScreenshotOwner)?.screenshots
val MediaLibrary.screenshots: ScreenshotLibrary get() = checkNotNull(enrichment.screenshots)

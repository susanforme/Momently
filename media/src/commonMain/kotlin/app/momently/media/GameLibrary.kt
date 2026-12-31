package app.momently.media

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

enum class GameOwnership { OWNED, SUBSCRIPTION, LENT, WISHLIST }

enum class GameStatus { BACKLOG, PLAYING, PAUSED, COMPLETED, DROPPED }

fun validCustomGameTitle(title: String): Boolean = title.length <= 1024 && title.none(Char::isISOControl)

/** Each platform/edition has its own progress. Prior minutes exclude sessions logged here. */
data class GameDraft(
    val title: String,
    val platform: String = "",
    val edition: String = "",
    val status: GameStatus = GameStatus.BACKLOG,
    val priorMinutes: Int = 0,
    val rating: Int? = null,
    val favorite: Boolean = false,
    val notes: String = "",
    val developer: String = "",
    val publisher: String = "",
    val genre: String = "",
    val releaseDate: LocalDate? = null,
    val startedOn: LocalDate? = null,
    val completedOn: LocalDate? = null,
    val device: String = "",
    val ownership: GameOwnership? = null,
    val customTitle: String = "",
) {
    // The original title remains the identity used for metadata and store matching.
    val displayTitle: String get() = customTitle.ifBlank { title }

    init {
        require(title.isNotBlank())
        require(validCustomGameTitle(customTitle))
        require(priorMinutes >= 0)
        validateRating(rating)
        require(listOfNotNull(releaseDate, startedOn, completedOn).all { it.year in 1..9999 })
        require(startedOn == null || completedOn == null || startedOn <= completedOn)
    }
}

data class GameSession(
    val id: String, val date: LocalDate, val minutes: Int, val note: String = "",
    val startedAt: LocalTime? = null,
)

data class Game(
    val id: String,
    val details: GameDraft,
    val sessions: List<GameSession>,
    val holdings: List<GameHolding> = emptyList(),
    val consoleMinutes: Long? = null,
    val consoleDays: Map<LocalDate, Long> = emptyMap(),
) {
    val manualMinutes: Long = details.priorMinutes + sessions.sumOf { it.minutes.toLong() }
    // A dated local note may describe play already counted by the store.
    val storeMinutes: Long? = holdings.mapNotNull { it.item.minutes }.takeIf { it.isNotEmpty() }?.sum()
    val totalMinutes: Long = storeMinutes ?: consoleMinutes ?: manualMinutes

    fun matches(query: String): Boolean = with(details) {
        val term = query.trim()
        listOf(title, customTitle, platform, edition, developer, publisher, genre, notes).any { it.contains(term, true) } ||
            holdings.any { it.item.store.name.contains(term, true) || it.item.externalId.contains(term, true) ||
                it.item.title.contains(term, true) }
    }
}

enum class GameRelationType { OTHER_PLATFORM, EDITION_OF, REMAKE_OF, DLC_OF }

/** The source is the variant, the target its base. Another platform is symmetric. */
data class GameRelation(val sourceId: String, val targetId: String, val type: GameRelationType) {
    init {
        require(sourceId.isNotBlank() && targetId.isNotBlank() && sourceId != targetId)
    }

    fun otherId(id: String): String? = when (id) {
        sourceId -> targetId
        targetId -> sourceId
        else -> null
    }
}

interface GameLibrary {
    val catalog: GameCatalogStore? get() = null
    suspend fun previewStoreGames(items: List<StoreGame>): List<StorePreview>
    suspend fun confirmStoreGames(selected: List<StorePreview>): List<String>

    /** Only links between active entries are visible. Trashing either entry keeps the link. */
    val relations: Flow<List<GameRelation>>
    /** Create a separate edition and link it in the same transaction. */
    suspend fun addPlatform(
        gameId: String, platform: String, edition: String, device: String = "",
        ownership: GameOwnership? = null, priorMinutes: Int = 0,
    ): String
    suspend fun addRelation(relation: GameRelation)
    suspend fun removeRelation(relation: GameRelation)

    val games: Flow<List<Game>>
    suspend fun saveGame(id: String?, game: GameDraft, source: MetadataCandidate? = null): String
    suspend fun logSession(gameId: String, date: LocalDate, minutes: Int, note: String = "", startedAt: LocalTime? = null)
    /** Keep the existing note when omitted. An explicit empty string clears it. */
    suspend fun editSession(sessionId: String, date: LocalDate, minutes: Int, note: String? = null, startedAt: LocalTime? = null)
}

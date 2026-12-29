package app.momently.media

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

enum class GameStatus { BACKLOG, PLAYING, PAUSED, COMPLETED, DROPPED }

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
) {
    init {
        require(title.isNotBlank())
        require(priorMinutes >= 0)
        validateRating(rating)
        require(listOfNotNull(releaseDate, startedOn, completedOn).all { it.year in 1..9999 })
        require(startedOn == null || completedOn == null || startedOn <= completedOn)
    }
}

data class GameSession(val id: String, val date: LocalDate, val minutes: Int, val note: String = "")

data class Game(val id: String, val details: GameDraft, val sessions: List<GameSession>) {
    val totalMinutes: Long = details.priorMinutes + sessions.sumOf { it.minutes.toLong() }

    fun matches(query: String): Boolean = with(details) {
        listOf(title, platform, edition, developer, publisher, genre, notes).any { it.contains(query.trim(), ignoreCase = true) }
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
    /** Only links between active entries are visible. Trashing either entry keeps the link. */
    val relations: Flow<List<GameRelation>>
    suspend fun addRelation(relation: GameRelation)
    suspend fun removeRelation(relation: GameRelation)

    val games: Flow<List<Game>>
    suspend fun saveGame(id: String?, game: GameDraft, source: MetadataCandidate? = null): String
    suspend fun logSession(gameId: String, date: LocalDate, minutes: Int, note: String = "")
    /** Keep the existing note when omitted. An explicit empty string clears it. */
    suspend fun editSession(sessionId: String, date: LocalDate, minutes: Int, note: String? = null)
}

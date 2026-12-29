package app.momently.media

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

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
) {
    init {
        require(title.isNotBlank())
        require(priorMinutes >= 0)
        validateRating(rating)
    }
}

data class GameSession(val id: String, val date: LocalDate, val minutes: Int)

data class Game(val id: String, val details: GameDraft, val sessions: List<GameSession>) {
    val totalMinutes: Long = details.priorMinutes + sessions.sumOf { it.minutes.toLong() }

    fun matches(query: String): Boolean = with(details) {
        listOf(title, platform, edition, notes).any { it.contains(query.trim(), ignoreCase = true) }
    }
}

fun isValidSessionDate(
    date: LocalDate,
    today: LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault()),
): Boolean = date.year > 0 && date <= today

interface GameLibrary {
    val games: Flow<List<Game>>
    suspend fun saveGame(id: String?, game: GameDraft): String
    suspend fun logSession(gameId: String, date: LocalDate, minutes: Int)
    suspend fun editSession(sessionId: String, date: LocalDate, minutes: Int)
}

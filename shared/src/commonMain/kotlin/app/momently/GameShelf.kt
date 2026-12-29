package app.momently

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.momently.media.Game
import app.momently.media.GameDraft
import app.momently.media.GameLibrary
import app.momently.media.GameSession
import app.momently.media.GameStatus
import app.momently.media.isValidEventDate
import app.momently.media.MediaKind
import app.momently.resources.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

@Composable
private fun GameStatus.label() = stringResource(
    when (this) {
        GameStatus.BACKLOG -> Res.string.game_backlog
        GameStatus.PLAYING -> Res.string.game_playing
        GameStatus.PAUSED -> Res.string.game_paused
        GameStatus.COMPLETED -> Res.string.game_completed
        GameStatus.DROPPED -> Res.string.game_dropped
    },
)

@Composable
private fun durationLabel(minutes: Long) =
    stringResource(Res.string.game_time, (minutes / 60).toString(), (minutes % 60).toString())

@Composable
private fun Game.summary() = listOf(
    details.platform, details.edition, details.status.label(), durationLabel(totalMinutes),
).filter { it.isNotBlank() }.joinToString(" · ")

@Composable
internal fun GameShelf(library: GameLibrary, request: OpenEntry?) {
    var adding by rememberSaveable { mutableStateOf(false) }
    RecordShelf(
        kind = MediaKind.GAME,
        request = request,
        records = library.games,
        id = { it.id },
        title = { it.details.title },
        activity = { game -> game.sessions.firstOrNull()?.date },
        caption = { game, date ->
            val info = game.details
            val summary = listOf(info.platform, info.edition, info.status.label())
                .filter(String::isNotBlank).joinToString(" · ")
            ShelfCaption(summary, info.rating, info.favorite, date)
        },
        filters = listOf(
            ShelfFilter<Game>(GameStatus.PLAYING.label()) { it.details.status == GameStatus.PLAYING },
            ShelfFilter<Game>(GameStatus.COMPLETED.label()) { it.details.status == GameStatus.COMPLETED },
            ShelfFilter<Game>(stringResource(Res.string.filter_favorites)) { it.details.favorite },
            ShelfFilter<Game>(stringResource(Res.string.shelves_rated)) { it.details.rating != null },
        ),
        matches = { game, query -> game.matches(query) },
        addLabel = stringResource(Res.string.game_add),
        onAdd = { adding = true },
        details = { game, _, _ -> GameDetails(library, game) },
    )
    if (adding) GameEditor(library, null) { adding = false }
}

@Composable
private fun GameDetails(library: GameLibrary, game: Game) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var logging by rememberSaveable { mutableStateOf(false) }
    var editingSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    val details = game.details
    Text(stringResource(Res.string.game_total), style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(durationLabel(game.totalMinutes), style = MaterialTheme.typography.headlineSmall)
    ShelfActions(stringResource(Res.string.game_log), "gameLog", { logging = true },
        stringResource(Res.string.game_edit), { editing = true })
    if (details.notes.isNotBlank()) Text(details.notes)
    HorizontalDivider()
    Text(stringResource(Res.string.game_history) + "  ·  " + game.sessions.size,
        style = MaterialTheme.typography.titleMedium)
    if (details.priorMinutes > 0) {
        Text(stringResource(Res.string.game_prior) + " · " + details.priorMinutes)
    }
    if (game.sessions.isEmpty()) Text(stringResource(Res.string.game_no_sessions))
    game.sessions.forEach { session ->
        key(session.id) {
            TextButton(
                onClick = { editingSessionId = session.id },
                modifier = Modifier.testTag("gameSessionEdit"),
            ) {
                Text(stringResource(
                    Res.string.game_edit_session_action,
                    session.date.toString(),
                    durationLabel(session.minutes.toLong()),
                ))
            }
        }
    }
    if (editing) GameEditor(library, game) { editing = false }
    if (logging) SessionEditor(library, game, null) { logging = false }
    editingSessionId?.let { id ->
        game.sessions.firstOrNull { it.id == id }?.let { session ->
            key(id) { SessionEditor(library, game, session) { editingSessionId = null } }
        }
    }
}

@Composable
private fun GameEditor(library: GameLibrary, game: Game?, dismiss: () -> Unit) {
    val initial = game?.details
    val initialRating = initial?.rating?.let(::ratingText).orEmpty()
    val initialPrior = initial?.priorMinutes?.takeIf { it != 0 }?.toString().orEmpty()
    var title by rememberSaveable { mutableStateOf(initial?.title.orEmpty()) }
    var platform by rememberSaveable { mutableStateOf(initial?.platform.orEmpty()) }
    var edition by rememberSaveable { mutableStateOf(initial?.edition.orEmpty()) }
    var status by rememberSaveable { mutableStateOf((initial?.status ?: GameStatus.BACKLOG).name) }
    var prior by rememberSaveable { mutableStateOf(initialPrior) }
    var rating by rememberSaveable { mutableStateOf(initialRating) }
    var notes by rememberSaveable { mutableStateOf(initial?.notes.orEmpty()) }
    var favorite by rememberSaveable { mutableStateOf(initial?.favorite == true) }
    val minutes = if (prior.isBlank()) 0 else prior.toIntOrNull()?.takeIf { it >= 0 }
    val score = parseRating(rating.trim())
    val dirty = title != initial?.title.orEmpty() || platform != initial?.platform.orEmpty() ||
        edition != initial?.edition.orEmpty() || status != (initial?.status ?: GameStatus.BACKLOG).name ||
        prior != initialPrior || rating != initialRating || notes != initial?.notes.orEmpty() ||
        favorite != (initial?.favorite == true)

    EntryDialog(
        title = stringResource(if (game == null) Res.string.game_add else Res.string.game_edit),
        dirty = dirty,
        valid = title.isNotBlank() && minutes != null && (rating.isBlank() || score != null),
        onDismiss = dismiss,
        onSave = {
            library.saveGame(
                game?.id,
                GameDraft(title, platform, edition, GameStatus.valueOf(status), checkNotNull(minutes), score, favorite, notes),
            )
        },
    ) {
        OutlinedTextField(
            title, { title = it }, Modifier.fillMaxWidth().testTag("gameTitle"), singleLine = true,
            label = { Text(stringResource(Res.string.game_title)) },
            isError = dirty && title.isBlank(),
        )
        if (dirty && title.isBlank()) Text(stringResource(Res.string.game_required), color = MaterialTheme.colorScheme.error)
        OutlinedTextField(
            platform, { platform = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(Res.string.game_platform)) },
        )
        OutlinedTextField(
            edition, { edition = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(Res.string.game_edition)) },
        )
        Text(stringResource(Res.string.game_status))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
            GameStatus.entries.forEach { option ->
                FilterChip(status == option.name, { status = option.name }, label = { Text(option.label()) })
            }
        }
        OutlinedTextField(
            prior, { prior = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(Res.string.game_prior)) },
            isError = minutes == null,
            supportingText = {
                Text(stringResource(if (minutes == null) Res.string.game_nonnegative else Res.string.game_prior_hint))
            },
        )
        RatingField(rating) { rating = it }
        FavoriteField(favorite) { favorite = it }
        OutlinedTextField(
            notes, { notes = it }, Modifier.fillMaxWidth(), minLines = 2,
            label = { Text(stringResource(Res.string.game_notes)) },
        )
    }
}

@Composable
private fun SessionEditor(
    library: GameLibrary,
    game: Game,
    session: GameSession?,
    dismiss: () -> Unit,
) {
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    val initialDay = (session?.date ?: today).toString()
    val initialDuration = session?.minutes?.toString().orEmpty()
    var day by rememberSaveable { mutableStateOf(initialDay) }
    var duration by rememberSaveable { mutableStateOf(initialDuration) }
    val date = runCatching { LocalDate.parse(day.trim()) }.getOrNull()?.takeIf { isValidEventDate(it, today) }
    val minutes = duration.toIntOrNull()?.takeIf { it > 0 }
    EntryDialog(
        title = stringResource(if (session == null) Res.string.game_log else Res.string.game_edit_session),
        dirty = duration != initialDuration || day != initialDay,
        valid = date != null && minutes != null,
        onDismiss = dismiss,
        onSave = {
            val playedOn = checkNotNull(date)
            val amount = checkNotNull(minutes)
            if (session == null) library.logSession(game.id, playedOn, amount)
            else library.editSession(session.id, playedOn, amount)
        },
    ) {
        Text(game.details.title, style = MaterialTheme.typography.titleMedium)
        Text(game.summary())
        OutlinedTextField(
            day, { day = it }, Modifier.fillMaxWidth().testTag("gameDay"), singleLine = true, isError = date == null,
            label = { Text(stringResource(Res.string.game_played)) },
        )
        if (date == null) Text(stringResource(Res.string.game_date_error), color = MaterialTheme.colorScheme.error)
        OutlinedTextField(
            duration, { duration = it }, Modifier.fillMaxWidth().testTag("gameDuration"), singleLine = true,
            isError = (session != null || duration.isNotEmpty()) && minutes == null,
            label = { Text(stringResource(Res.string.game_minutes)) },
        )
        if ((session != null || duration.isNotEmpty()) && minutes == null) {
            Text(stringResource(Res.string.game_positive), color = MaterialTheme.colorScheme.error)
        }
    }
}

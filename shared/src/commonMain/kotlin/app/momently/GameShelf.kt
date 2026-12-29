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
import app.momently.media.GameStatus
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
internal fun GameShelf(library: GameLibrary) {
    var adding by rememberSaveable { mutableStateOf(false) }
    RecordShelf(
        records = library.games,
        id = { it.id },
        title = { it.details.title },
        subtitle = { it.summary() },
        favorite = { it.details.favorite },
        matches = { game, query -> game.matches(query) },
        addLabel = stringResource(Res.string.game_add),
        onAdd = { adding = true },
        details = { game -> key(game.id) { GameDetails(library, game) } },
    )
    if (adding) GameEditor(library, null) { adding = false }
}

@Composable
private fun GameDetails(library: GameLibrary, game: Game) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var logging by rememberSaveable { mutableStateOf(false) }
    val details = game.details
    Text(listOf(details.platform, details.edition, details.status.label())
        .filter { it.isNotBlank() }.joinToString(" · "))
    Text(stringResource(Res.string.game_total), style = MaterialTheme.typography.labelLarge)
    Text(durationLabel(game.totalMinutes), style = MaterialTheme.typography.headlineMedium)
    details.rating?.let { Text(stringResource(Res.string.game_rating, ratingText(it))) }
    if (details.notes.isNotBlank()) Text(details.notes)
    Button(onClick = { logging = true }, modifier = Modifier.testTag("gameLog")) { Text(stringResource(Res.string.game_log)) }
    OutlinedButton(onClick = { editing = true }) { Text(stringResource(Res.string.game_edit)) }
    HorizontalDivider()
    Text(stringResource(Res.string.game_history), style = MaterialTheme.typography.titleMedium)
    if (details.priorMinutes > 0) {
        Text(stringResource(Res.string.game_prior) + " · " + details.priorMinutes)
    }
    if (game.sessions.isEmpty()) Text(stringResource(Res.string.game_no_sessions))
    game.sessions.forEach { session ->
        Text("${session.date} · ${durationLabel(session.minutes.toLong())}")
    }
    if (editing) GameEditor(library, game) { editing = false }
    if (logging) SessionEditor(library, game) { logging = false }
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
private fun SessionEditor(library: GameLibrary, game: Game, dismiss: () -> Unit) {
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    var day by rememberSaveable { mutableStateOf(today.toString()) }
    var duration by rememberSaveable { mutableStateOf("") }
    val date = runCatching { LocalDate.parse(day.trim()) }.getOrNull()?.takeIf { it <= today }
    val minutes = duration.toIntOrNull()?.takeIf { it > 0 }
    EntryDialog(
        title = stringResource(Res.string.game_log),
        dirty = duration.isNotBlank() || day != today.toString(),
        valid = date != null && minutes != null,
        onDismiss = dismiss,
        onSave = { library.logSession(game.id, checkNotNull(date), checkNotNull(minutes)) },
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
            isError = duration.isNotEmpty() && minutes == null,
            label = { Text(stringResource(Res.string.game_minutes)) },
        )
        if (duration.isNotEmpty() && minutes == null) {
            Text(stringResource(Res.string.game_positive), color = MaterialTheme.colorScheme.error)
        }
    }
}

package app.momently

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.momently.media.Game
import app.momently.media.LibraryManagement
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
internal fun GameStatus.label() = stringResource(
    when (this) {
        GameStatus.BACKLOG -> Res.string.game_backlog
        GameStatus.PLAYING -> Res.string.game_playing
        GameStatus.PAUSED -> Res.string.game_paused
        GameStatus.COMPLETED -> Res.string.game_completed
        GameStatus.DROPPED -> Res.string.game_dropped
    },
)

@Composable
private fun Game.summary() = listOf(
    details.platform, details.edition, details.status.label(),
    mediaDuration(knownPlaytimeMinutes),
).filter { it.isNotBlank() }.joinToString(" · ")

@Composable
internal fun GameShelf(library: GameLibrary, management: LibraryManagement, request: OpenEntry?) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var imported by remember { mutableStateOf<OpenEntry?>(null) }
    RecordShelf(
        kind = MediaKind.GAME,
        request = imported ?: request,
        tabs = { StoreEntry(library, banner = true) { id -> imported = OpenEntry(id) { imported = null } } },
        records = library.games,
        id = { it.id },
        title = { it.details.title },
        activity = { game -> game.sessions.firstOrNull()?.date },
        caption = { game, date ->
            val info = game.details
            val summary = listOf(game.storeLabels(), info.platform, info.edition, info.status.label())
                .filter(String::isNotBlank).distinct().joinToString(" · ")
            ShelfCaption(summary, info.rating, info.favorite, date, year = info.releaseDate?.year,
                playTime = mediaDuration(game.knownPlaytimeMinutes, DurationStyle.Compact))
        },
        rating = { it.details.rating },
        metricLabel = stringResource(Res.string.shelf_play_time), metric = { it.knownPlaytimeMinutes ?: -1L },
        filters = listOf(
            ShelfFilter<Game>(GameStatus.PLAYING.label()) { it.details.status == GameStatus.PLAYING },
            ShelfFilter<Game>(GameStatus.COMPLETED.label()) { it.details.status == GameStatus.COMPLETED },
            ShelfFilter<Game>(stringResource(Res.string.filter_favorites), ShelfFacet.Favorite) { it.details.favorite },
            ShelfFilter<Game>(stringResource(Res.string.shelves_rated), ShelfFacet.Rating) { it.details.rating != null },
            ShelfFilter<Game>(stringResource(Res.string.shelf_unrated), ShelfFacet.Rating) { it.details.rating == null },
            ShelfFilter<Game>(GameStatus.BACKLOG.label()) { it.details.status == GameStatus.BACKLOG },
            ShelfFilter<Game>(GameStatus.PAUSED.label()) { it.details.status == GameStatus.PAUSED },
            ShelfFilter<Game>(GameStatus.DROPPED.label()) { it.details.status == GameStatus.DROPPED },
        ),
        matches = { game, query ->
            game.matches(query) || game.details.releaseDate?.toString()?.contains(query) == true ||
                game.sessions.any { it.note.contains(query, true) }
        },
        addLabel = stringResource(Res.string.game_add),
        onAdd = { adding = true },
        addDialog = { entries, created ->
            if (adding) UnifiedAdd(MediaKind.GAME, Res.string.game_add, { adding = false }, created,
                introduction = { query ->
                    if (query.isBlank()) StoreEntry(library) { id -> adding = false; created(id) }
                    else StoreBrowseLinks(query)
                },
                local = { term ->
                    entries.filter { it.matches(term) }.map {
                        AddMatch(it.id, it.details.title, listOf(it.details.platform, it.details.edition).filter { part -> part.isNotBlank() }.joinToString(" · "))
                    }
                }) { saved, close -> GameEditor(library, null, entries, saved, dismiss = close) }
        },
        fullDetails = { game, games, close, open -> key(game.id) { GameDetailPage(library, management, game, games, close, open) } },
        details = { _, _, _ -> },
    )
}

@Composable
internal fun GameEditor(
    library: GameLibrary, game: Game?, known: List<Game> = emptyList(),
    created: (String) -> Unit = {}, dismiss: () -> Unit,
) {
    val add = LocalAddDraft.current
    val source = rememberDraftSource(add?.source)
    val facts = add?.facts
    val initial = game?.details ?: add?.title?.takeIf(String::isNotBlank)?.let {
        GameDraft(it, platform = facts?.platforms?.singleOrNull().orEmpty(), developer = facts?.developers?.joinToString().orEmpty(),
            publisher = facts?.publishers?.joinToString().orEmpty(), genre = facts?.genres?.joinToString().orEmpty(),
            releaseDate = facts?.dates?.minOrNull())
    }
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
    var expanded by rememberSaveable { mutableStateOf(false) }
    var developer by rememberSaveable { mutableStateOf(initial?.developer.orEmpty()) }
    var publisher by rememberSaveable { mutableStateOf(initial?.publisher.orEmpty()) }
    var genre by rememberSaveable { mutableStateOf(initial?.genre.orEmpty()) }
    val initialRelease = initial?.releaseDate?.toString().orEmpty()
    val initialStart = initial?.startedOn?.toString().orEmpty()
    val initialFinish = initial?.completedOn?.toString().orEmpty()
    var release by rememberSaveable { mutableStateOf(initialRelease) }
    var started by rememberSaveable { mutableStateOf(initialStart) }
    var finished by rememberSaveable { mutableStateOf(initialFinish) }
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    fun date(text: String) = if (text.isBlank()) null else runCatching { LocalDate.parse(text.trim()) }.getOrNull()
        ?.takeIf { it.year in 1..9999 }
    val releaseDate = date(release)
    val startedOn = date(started)?.takeIf { isValidEventDate(it, today) }
    val completedOn = date(finished)?.takeIf { isValidEventDate(it, today) }
    val badRelease = release.isNotBlank() && releaseDate == null
    val badStart = started.isNotBlank() && startedOn == null
    val badFinish = finished.isNotBlank() && completedOn == null
    val outOfOrder = startedOn != null && completedOn != null && completedOn < startedOn
    val datesValid = !badRelease && !badStart && !badFinish && !outOfOrder
    val minutes = if (prior.isBlank()) 0 else prior.toIntOrNull()?.takeIf { it >= 0 }
    val score = parseRating(rating.trim())
    val dirty = title != initial?.title.orEmpty() || platform != initial?.platform.orEmpty() ||
        edition != initial?.edition.orEmpty() || status != (initial?.status ?: GameStatus.BACKLOG).name ||
        prior != initialPrior || rating != initialRating || notes != initial?.notes.orEmpty() ||
        favorite != (initial?.favorite == true) || developer != initial?.developer.orEmpty() ||
        publisher != initial?.publisher.orEmpty() || genre != initial?.genre.orEmpty() ||
        release != initialRelease || started != initialStart || finished != initialFinish

    EntryDialog(
        title = stringResource(if (game == null) Res.string.game_add else Res.string.game_edit),
        dirty = dirty || source.value != add?.source,
        valid = title.isNotBlank() && datesValid && minutes != null && (rating.isBlank() || score != null),
        onDismiss = dismiss,
        findDuplicate = { duplicateGame(known, title, platform, edition) },
        onSave = {
            val savedId = library.saveGame(
                game?.id,
                GameDraft(
                    title, platform, edition, GameStatus.valueOf(status), checkNotNull(minutes), score, favorite, notes,
                    developer = developer, publisher = publisher, genre = genre, releaseDate = releaseDate,
                    startedOn = startedOn, completedOn = completedOn,
                ),
                source = if (game == null) source.value else null,
            )
            if (game == null) created(savedId)
        },
    ) {
        if (game == null && add?.source == null) DraftSource(MediaKind.GAME, title, source) { title = it }
        val edit = EditCandidateDetails()
        if (edit || title.isBlank()) OutlinedTextField(
            title, { title = it }, Modifier.fillMaxWidth().testTag("gameTitle"), singleLine = true,
            label = { Text(stringResource(Res.string.game_title)) },
            isError = dirty && title.isBlank(),
        )
        if (dirty && title.isBlank()) Text(stringResource(Res.string.game_required), color = MaterialTheme.colorScheme.error)
        OutlinedTextField(
            platform, { platform = it }, Modifier.fillMaxWidth().testTag("gamePlatform"), singleLine = true,
            label = { Text(stringResource(Res.string.game_platform)) },
        )
        OutlinedTextField(
            edition, { edition = it }, Modifier.fillMaxWidth().testTag("gameEdition"), singleLine = true,
            label = { Text(stringResource(Res.string.game_edition)) },
        )
        if (edit) WikiFieldPicker(
            kind = MediaKind.GAME, owner = game?.id, draft = source.value,
            targets = listOf(
                WikiTarget(WikiField.Platform, { platform }) { platform = it },
                WikiTarget(WikiField.Developer, { developer }) { developer = it },
                WikiTarget(WikiField.Publisher, { publisher }) { publisher = it },
                WikiTarget(WikiField.Genre, { genre }) { genre = it },
                WikiTarget(WikiField.Release, { release }) { release = it },
            ),
        ) { expanded = true }
        TextButton({ expanded = !expanded }, Modifier.testTag("gameInfo")) {
            Text(stringResource(Res.string.game_info))
            StitchIcon(if (expanded) Glyph.Close else Glyph.ChevronRight)
        }
        if (expanded) {
            OutlinedTextField(developer, { developer = it }, Modifier.fillMaxWidth().testTag("gameDeveloper"),
                label = { Text(stringResource(Res.string.game_developer)) }, singleLine = true)
            OutlinedTextField(publisher, { publisher = it }, Modifier.fillMaxWidth().testTag("gamePublisher"),
                label = { Text(stringResource(Res.string.game_publisher)) }, singleLine = true)
            OutlinedTextField(genre, { genre = it }, Modifier.fillMaxWidth().testTag("gameGenre"),
                label = { Text(stringResource(Res.string.game_genre)) }, singleLine = true)
            Text(stringResource(Res.string.game_date_format), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(release, { release = it }, Modifier.fillMaxWidth().testTag("gameRelease"),
                label = { Text(stringResource(Res.string.game_release)) }, singleLine = true, isError = badRelease)
            OutlinedTextField(started, { started = it }, Modifier.fillMaxWidth().testTag("gameStarted"),
                label = { Text(stringResource(Res.string.game_started)) }, singleLine = true, isError = badStart)
            OutlinedTextField(finished, { finished = it }, Modifier.fillMaxWidth().testTag("gameCompleted"),
                label = { Text(stringResource(Res.string.game_finished)) }, singleLine = true, isError = badFinish || outOfOrder)
        }
        if (!datesValid) Text(stringResource(when {
            badRelease -> Res.string.game_release_error
            outOfOrder -> Res.string.game_order_error
            else -> Res.string.game_date_error
        }), color = MaterialTheme.colorScheme.error)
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
internal fun SessionEditor(
    library: GameLibrary,
    game: Game,
    session: GameSession?,
    dismiss: () -> Unit,
    targets: List<Game> = emptyList(),
) {
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    var selectedId by rememberSaveable(game.id) { mutableStateOf(game.id) }
    val target = if (selectedId == game.id) game else targets.find { it.id == selectedId }
    val initialDay = (session?.date ?: today).toString()
    val initialDuration = session?.minutes?.toString().orEmpty()
    var note by rememberSaveable { mutableStateOf(session?.note.orEmpty()) }
    var day by rememberSaveable { mutableStateOf(initialDay) }
    var duration by rememberSaveable { mutableStateOf(initialDuration) }
    val date = runCatching { LocalDate.parse(day.trim()) }.getOrNull()?.takeIf { isValidEventDate(it, today) }
    val minutes = duration.toIntOrNull()?.takeIf { it > 0 }
    EntryDialog(
        title = stringResource(if (session == null) Res.string.record_play else Res.string.game_edit_session),
        dirty = duration != initialDuration || day != initialDay || note != session?.note.orEmpty(),
        valid = date != null && minutes != null && target != null,
        onDismiss = dismiss,
        onSave = {
            val playedOn = checkNotNull(date)
            val amount = checkNotNull(minutes)
            if (session == null) library.logSession(checkNotNull(target).id, playedOn, amount, note)
            else library.editSession(session.id, playedOn, amount, note)
        },
    ) {
        Text(game.details.title, style = MaterialTheme.typography.titleMedium)
        if (session == null && (targets.size > 1 || target == null)) {
            Text(stringResource(Res.string.archive_target), style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                targets.forEach { record ->
                    val label = listOf(record.storeLabels(), record.details.platform, record.details.edition)
                        .filter(String::isNotBlank).distinct().joinToString(" · ")
                    FilterChip(record.id == selectedId, { selectedId = record.id }, {
                        Text(label.ifBlank { record.details.title })
                    }, Modifier.testTag("gameLogTarget-" + record.id))
                }
            }
        }
        if (target == null) Text(stringResource(Res.string.log_missing), color = MaterialTheme.colorScheme.error)
        else Text(target.summary())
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
        OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth().testTag("gameSessionNote"),
            label = { Text(stringResource(Res.string.record_note)) }, minLines = 2, maxLines = 5)
    }
}

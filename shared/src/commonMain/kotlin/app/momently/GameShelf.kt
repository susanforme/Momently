package app.momently

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.momently.media.Game
import app.momently.media.GamePage
import app.momently.media.ProviderId
import app.momently.media.LibraryManagement
import app.momently.media.GameDraft
import app.momently.media.GameLibrary
import app.momently.media.GameOwnership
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

internal fun Game.shelfPlatforms(): List<String> =
    (holdings.map { it.item.store.label } + archivePlatformName(details.platform))
        .filter(String::isNotBlank).distinctBy { it.lowercase() }

@Composable
internal fun GameShelf(library: GameLibrary, management: LibraryManagement, request: OpenEntry?) {
    GameWorkspace { GameCollection(library, management, request) }
}

@Composable
private fun GameCollection(library: GameLibrary, management: LibraryManagement, request: OpenEntry?) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var imported by remember { mutableStateOf<OpenEntry?>(null) }
    val storedNames = rememberSteamTitles() ?: run {
        BusySpinner()
        return
    }
    val preferred = preferredMetadataLanguage()
    val titles = remember(storedNames, preferred) { GameTitles(storedNames, preferred) }
    val importer = rememberGameImportAction(library, embedded = true) { id -> imported = OpenEntry(id) { imported = null } }
    RecordShelf(
        kind = MediaKind.GAME,
        request = imported ?: request,
        platformImport = importer,
        records = library.games,
        id = { it.id },
        title = titles::primary,
        tileTitle = { titles.display(it) },
        activity = { game -> game.sessions.firstOrNull()?.date },
        caption = { game, date ->
            val info = game.details
            val platforms = game.shelfPlatforms()
            val minutes = game.knownPlaytimeMinutes
            val summary = (platforms + info.edition + info.status.label()).filter(String::isNotBlank).joinToString(" · ")
            ShelfCaption(summary, info.rating, info.favorite, date, year = info.releaseDate?.year, platforms = platforms,
                playTime = mediaDuration(minutes, DurationStyle.Compact),
                posterLabel = minutes?.let { mediaDuration(it, DurationStyle.Poster) })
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
        ) + gamePlatforms.map { platform ->
            ShelfFilter<Game>(platform, ShelfFacet.Platform) { game ->
                game.shelfPlatforms().any { it.equals(platform, ignoreCase = true) }
            }
        },
        matches = { game, query ->
            titles.matches(game, query) || game.details.releaseDate?.toString()?.contains(query) == true ||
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
                    entries.filter { titles.matches(it, term) }.map {
                        AddMatch(it.id, titles.primary(it), listOf(it.details.platform, it.details.edition).filter { part -> part.isNotBlank() }.joinToString(" · "))
                    }
                }) { saved, close -> GameEditor(library, null, entries, saved, dismiss = close) }
        },
        fullDetails = { game, games, close, open ->
            key(game.id) { GameDetailPage(library, management, game, games, titles, close, open) }
        },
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
    val matching = duplicateContext(source.value, game?.id, known.isEmpty())
    val candidates = if (game == null) known else remember(library) { library.games }.collectAsState(emptyList()).value
    val facts = add?.facts
    val initial = game?.details ?: add?.title?.takeIf(String::isNotBlank)?.let {
        GameDraft(it, platform = facts?.platforms?.singleOrNull().orEmpty(), developer = facts?.developers?.joinToString().orEmpty(),
            publisher = facts?.publishers?.joinToString().orEmpty(), genre = facts?.genres?.joinToString().orEmpty(),
            releaseDate = facts?.dates?.minOrNull())
    }
    val initialRating = initial?.rating?.let(::ratingText).orEmpty()
    val initialPrior = initial?.priorMinutes?.takeIf { it != 0 }?.toString().orEmpty()
    var title by rememberSaveable { mutableStateOf(initial?.title.orEmpty()) }
    var customTitle by rememberSaveable { mutableStateOf(initial?.customTitle.orEmpty()) }
    var platform by rememberSaveable { mutableStateOf(initial?.platform.orEmpty()) }
    var edition by rememberSaveable { mutableStateOf(initial?.edition.orEmpty()) }
    val deviceField = rememberTextFieldState(initial?.device.orEmpty())
    val device = deviceField.text.toString()
    var ownership by rememberSaveable { mutableStateOf(initial?.ownership?.name) }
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
    val dirty = customTitle != initial?.customTitle.orEmpty() ||
        title != initial?.title.orEmpty() || platform != initial?.platform.orEmpty() ||
        device != initial?.device.orEmpty() || ownership != initial?.ownership?.name ||
        edition != initial?.edition.orEmpty() || status != (initial?.status ?: GameStatus.BACKLOG).name ||
        prior != initialPrior || rating != initialRating || notes != initial?.notes.orEmpty() ||
        favorite != (initial?.favorite == true) || developer != initial?.developer.orEmpty() ||
        publisher != initial?.publisher.orEmpty() || genre != initial?.genre.orEmpty() ||
        release != initialRelease || started != initialStart || finished != initialFinish

    EntryDialog(
        title = stringResource(if (game == null) Res.string.game_add else Res.string.game_edit),
        dirty = dirty || source.value != add?.source,
        valid = matching.ready && title.isNotBlank() && datesValid && minutes != null && (rating.isBlank() || score != null),
        onDismiss = dismiss,
        findDuplicate = {
            if (game != null && title == game.details.title && platform == game.details.platform &&
                edition == game.details.edition && releaseDate == game.details.releaseDate &&
                developer == game.details.developer && customTitle == game.details.customTitle) null
            else duplicateGame(candidates, title, platform, edition, matching, releaseDate?.year, developer, customTitle)
        },
        onSave = {
            val savedId = library.saveGame(
                game?.id,
                GameDraft(
                    title, platform, edition, GameStatus.valueOf(status), checkNotNull(minutes), score, favorite, notes,
                    developer = developer, publisher = publisher, genre = genre, releaseDate = releaseDate,
                    startedOn = startedOn, completedOn = completedOn,
                    device = device, ownership = ownership?.let { GameOwnership.valueOf(it) },
                    customTitle = customTitle.trim(),
                ),
                source = if (game == null) source.value?.let { item ->
                    if (item.provider == ProviderId.STEAM) checkNotNull(GamePage.Steam.resolve(item.externalId)) else item
                } else null,
            )
            if (game == null) created(savedId)
        },
    ) {
        if (game == null && add?.source == null) DraftSource(MediaKind.GAME, title, source) { title = it }
        val edit = EditCandidateDetails()
        if (edit || title.isBlank()) StitchTextField(
            title, { title = it }, Modifier.fillMaxWidth().testTag("gameTitle"), singleLine = true,
            label = { Text(stringResource(Res.string.game_title)) },
            isError = dirty && title.isBlank(),
        )
        if (dirty && title.isBlank()) Text(stringResource(Res.string.game_required), color = MaterialTheme.colorScheme.error)
        StitchTextField(
            customTitle, { name -> customTitle = name.filterNot(Char::isISOControl).take(1024) },
            Modifier.fillMaxWidth().testTag("gameCustomTitle"), singleLine = true,
            label = { Text(stringResource(Res.string.game_custom_title)) },
            supportingText = { Text(stringResource(Res.string.game_custom_title_hint)) },
        )
        StitchTextField(
            platform, { platform = it }, Modifier.fillMaxWidth().testTag("gamePlatform"), singleLine = true,
            label = { Text(stringResource(Res.string.game_platform)) },
        )
        StitchTextField(
            edition, { edition = it }, Modifier.fillMaxWidth().testTag("gameEdition"), singleLine = true,
            label = { Text(stringResource(Res.string.game_edition)) },
        )
        if (game != null) {
            GameField(stringResource(Res.string.game_form_device), "gameEditDevice", deviceField)
            if (game.holdings.isEmpty()) {
                OwnershipField(ownership?.let { GameOwnership.valueOf(it) }) { ownership = it.name }
            }
        }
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
        StitchTextButton({ expanded = !expanded }, Modifier.testTag("gameInfo")) {
            Text(stringResource(Res.string.game_info))
            StitchIcon(if (expanded) Glyph.Close else Glyph.ChevronRight)
        }
        if (expanded) {
            StitchTextField(developer, { developer = it }, Modifier.fillMaxWidth().testTag("gameDeveloper"),
                label = { Text(stringResource(Res.string.game_developer)) }, singleLine = true)
            StitchTextField(publisher, { publisher = it }, Modifier.fillMaxWidth().testTag("gamePublisher"),
                label = { Text(stringResource(Res.string.game_publisher)) }, singleLine = true)
            StitchTextField(genre, { genre = it }, Modifier.fillMaxWidth().testTag("gameGenre"),
                label = { Text(stringResource(Res.string.game_genre)) }, singleLine = true)
            Text(stringResource(Res.string.game_date_format), style = MaterialTheme.typography.bodySmall)
            StitchTextField(release, { release = it }, Modifier.fillMaxWidth().testTag("gameRelease"),
                label = { Text(stringResource(Res.string.game_release)) }, singleLine = true, isError = badRelease)
            StitchTextField(started, { started = it }, Modifier.fillMaxWidth().testTag("gameStarted"),
                label = { Text(stringResource(Res.string.game_started)) }, singleLine = true, isError = badStart)
            StitchTextField(finished, { finished = it }, Modifier.fillMaxWidth().testTag("gameCompleted"),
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
                StitchChoice(status == option.name, { status = option.name }, label = { Text(option.label()) })
            }
        }
        StitchTextField(
            prior, { prior = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(Res.string.game_prior)) },
            isError = minutes == null,
            supportingText = {
                Text(stringResource(if (minutes == null) Res.string.game_nonnegative else Res.string.game_prior_hint))
            },
        )
        RatingField(rating) { rating = it }
        FavoriteField(favorite) { favorite = it }
        StitchTextField(
            notes, { notes = it }, Modifier.fillMaxWidth(), minLines = 2,
            label = { Text(stringResource(Res.string.game_notes)) },
        )
    }
}

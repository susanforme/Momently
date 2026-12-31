package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.momently.media.MediaKind
import app.momently.media.MetadataCandidate
import app.momently.media.ProviderId
import app.momently.media.Movie
import app.momently.media.MovieInfo
import app.momently.media.MovieLibrary
import app.momently.media.WorkKey
import app.momently.media.WatchDraft
import app.momently.media.isValidEventDate
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

internal fun ratingText(halfPoints: Int): String =
    if (halfPoints % 2 == 0) (halfPoints / 2).toString() else (halfPoints / 2.0).toString()

internal fun parseRating(value: String): Int? {
    if (!Regex("""(?:[0-9]|10)(?:[.,][05])?""").matches(value)) return null
    return (value.replace(',', '.').toDouble() * 2).toInt().takeIf { it <= 20 }
}

@Composable
internal fun MovieEditor(
    library: MovieLibrary,
    movies: List<Movie>,
    mode: Editor,
    movie: Movie?,
    watchId: String?,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit,
) {
    val editingWatch = mode == Editor.Edit || mode == Editor.EditToday
    val original = if (editingWatch) movie?.watches?.firstOrNull { it.id == watchId } else null
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    val isNew = mode == Editor.New
    val showMetadata = isNew || mode == Editor.Metadata
    val add = LocalAddDraft.current
    val facts = add?.facts
    val initialTitle = if (mode == Editor.Metadata) movie?.title.orEmpty() else add?.title.orEmpty()
    val initialYear = if (mode == Editor.Metadata) movie?.year?.toString()?.padStart(4, '0').orEmpty()
        else add?.source?.screen?.date?.take(4) ?: facts?.dates?.minOrNull()?.year?.toString()?.padStart(4, '0').orEmpty()
    val screen = add?.source?.screen
    val initialInfo = when {
        mode == Editor.Metadata -> movie?.details ?: MovieInfo()
        screen != null -> MovieInfo(
            originalTitle = screen.original, premiereDate = runCatching { LocalDate.parse(screen.date) }.getOrNull(),
            genres = screen.genres, directors = screen.creators, cast = screen.cast, synopsis = add.source.description,
        )
        facts != null -> MovieInfo(originalTitle = facts.originalTitles.firstOrNull().orEmpty(),
            premiereDate = facts.dates.minOrNull(), genres = facts.genres.joinToString(),
            directors = facts.directors.joinToString(), cast = facts.cast.joinToString())
        else -> MovieInfo()
    }
    val showRating = isNew || mode == Editor.Rating
    val initialRating = if (isNew) "" else movie?.rating?.let(::ratingText).orEmpty()
    val initialDate = if (editingWatch) original?.date else today
    var linked by remember { mutableStateOf(false) }
    var lookup by remember { mutableStateOf(false) }
    var source by rememberDraftSource(add?.source)
    val titleField = rememberTextFieldState(initialTitle)
    val title = titleField.text.toString()
    val yearField = rememberTextFieldState(initialYear)
    val year = yearField.text.toString()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var originalTitle by rememberSaveable { mutableStateOf(initialInfo.originalTitle) }
    var premiere by rememberSaveable { mutableStateOf(initialInfo.premiereDate?.toString().orEmpty()) }
    var genres by rememberSaveable { mutableStateOf(initialInfo.genres) }
    var directors by rememberSaveable { mutableStateOf(initialInfo.directors) }
    var cast by rememberSaveable { mutableStateOf(initialInfo.cast) }
    var synopsis by rememberSaveable { mutableStateOf(initialInfo.synopsis) }
    var review by rememberSaveable { mutableStateOf(initialInfo.review) }
    val ratingField = rememberTextFieldState(initialRating)
    val rating = ratingField.text.toString()
    var watched by rememberSaveable { mutableStateOf(false) }
    var firstViewing by rememberSaveable { mutableStateOf(FirstViewing.Unknown) }
    var firstDate by rememberSaveable { mutableStateOf("") }
    var dateText by rememberSaveable { mutableStateOf((if (mode == Editor.EditToday) today else initialDate ?: today).toString()) }
    var unknown by rememberSaveable { mutableStateOf(mode != Editor.EditToday && initialDate == null) }
    var note by rememberSaveable { mutableStateOf(original?.note.orEmpty()) }
    var discard by rememberSaveable { mutableStateOf(false) }
    var duplicate by remember { mutableStateOf(false) }
    var validated by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val matching = if (showMetadata && movies.isNotEmpty()) {
        duplicateContext(source, if (isNew) null else movie?.id)
    } else null
    var movieDuplicate by remember { mutableStateOf<DuplicateEntry?>(null) }
    val showWatch = mode == Editor.Watch || editingWatch
    val date = if (!showWatch || unknown) null else runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()
    val score = parseRating(rating.trim())
    val badTitle = showMetadata && title.isBlank()
    val badYear = year.isNotBlank() && (year.length != 4 || !year.all(Char::isDigit) || year.toIntOrNull() !in 1..9999)
    val premiereDate = remember(premiere) {
        runCatching { LocalDate.parse(premiere.trim()) }.getOrNull()?.takeIf { it.year in 1..9999 }
    }
    val badPremiere = premiere.isNotBlank() && premiereDate == null
    val yearConflict = premiereDate != null && !badYear && year.isNotBlank() && premiereDate.year != year.toIntOrNull()
    val info = MovieInfo(originalTitle, premiereDate, genres, synopsis, directors, cast, review)
    val badRating = showRating && rating.isNotBlank() && score == null
    val badDate = showWatch && !unknown && (date == null || !isValidEventDate(date, today))
    val firstDay = when {
        !isNew || !watched || firstViewing == FirstViewing.Unknown -> null
        firstViewing == FirstViewing.Today -> today
        else -> runCatching { LocalDate.parse(firstDate.trim()) }.getOrNull()
    }
    val invalidFirstDay = isNew && watched && firstViewing == FirstViewing.Other &&
        (firstDay == null || !isValidEventDate(firstDay, today))
    // Keep the catalog fields in their expiring snapshot. Only explicit overrides belong in the journal.
    val journal = if (screen == null) info else MovieInfo(
        originalTitle = originalTitle.takeUnless { it == initialInfo.originalTitle }.orEmpty(),
        premiereDate = premiereDate.takeUnless { it == initialInfo.premiereDate },
        genres = genres.takeUnless { it == initialInfo.genres }.orEmpty(),
        synopsis = synopsis.takeUnless { it == initialInfo.synopsis }.orEmpty(),
        directors = directors.takeUnless { it == initialInfo.directors }.orEmpty(),
        cast = cast.takeUnless { it == initialInfo.cast }.orEmpty(), review = review,
    )
    var edition by rememberSaveable(movie?.id, watchId, mode) { mutableStateOf(original?.editionId) }
    val dirty = edition != original?.editionId || source != add?.source || title != initialTitle || year != initialYear || rating != initialRating ||
        info != initialInfo || premiere != initialInfo.premiereDate?.toString().orEmpty() ||
        watched || dateText != (initialDate ?: today).toString() ||
        unknown != (initialDate == null) || note != original?.note.orEmpty()

    fun dismiss() {
        when {
            saving -> return
            movieDuplicate != null -> movieDuplicate = null
            duplicate || discard -> { duplicate = false; discard = false }
            dirty -> discard = true
            else -> onDismiss()
        }
    }

    fun save() {
        if (saving || matching?.ready == false) return
        validated = true
        if (badTitle || badYear || badRating || badDate || invalidFirstDay || badPremiere || yearConflict) return
        if (matching != null && (isNew || title.trim() != initialTitle || year != initialYear ||
                originalTitle != initialInfo.originalTitle || premiereDate != initialInfo.premiereDate ||
                directors != initialInfo.directors)) {
            val key = WorkKey(MediaKind.MOVIE, title, aliases = setOf(originalTitle),
                year = year.toIntOrNull() ?: premiereDate?.year, creator = directors)
            val match = duplicateMovie(movies, key, matching)
            if (match != null && match != movieDuplicate) {
                movieDuplicate = match
                return
            }
        }
        movieDuplicate = null
        val changedSlot = mode == Editor.Watch || date != original?.date || edition != original?.editionId
        val sameDay = showWatch && changedSlot && date != null && movie?.watches?.any {
            it.id != original?.id && it.date == date && it.editionId == edition
        } == true
        if (sameDay && !duplicate) {
            duplicate = true
            return
        }
        duplicate = false
        failed = false
        linked = false
        saving = true
        scope.launch {
            try {
                val id = when (mode) {
                    Editor.New -> library.addMovie(title.trim(), year.toIntOrNull(), score,
                        firstWatch = firstDay?.let { WatchDraft(it, "") },
                        source = source, details = journal, seenWithoutHistory = watched && firstDay == null)
                    Editor.Metadata -> requireNotNull(movie).id.also {
                        library.editMovie(it, title.trim(), year.toIntOrNull(), info)
                    }
                    Editor.Watch -> requireNotNull(movie).id.also { id ->
                        val draft = WatchDraft(date, note.trim())
                        val cut = edition
                        if (cut == null) library.addWatch(id, draft) else library.addEditionWatch(id, cut, draft)
                    }
                    Editor.Edit, Editor.EditToday -> requireNotNull(movie).id.also {
                        library.editWatch(requireNotNull(original).id, WatchDraft(date, note.trim()), edition)
                    }
                    Editor.Rating -> requireNotNull(movie).id.also { library.setRating(it, score) }
                }
                onSaved(id)
            } catch (_: app.momently.media.AlreadyLinked) {
                linked = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                saving = false
            }
        }
    }

    if (lookup) {
        MovieLookup(title, LocalSources.current.service, { lookup = false }) { match ->
            source = match
            if (title.isBlank()) titleField.setTextAndPlaceCursorAtEnd(match.title)
            lookup = false
        }
    }
    if (lookup) return
    val compact = LocalShellCompact.current
    val frame = if (isNew) Modifier.safeDrawingPadding().padding(if (compact) 16.dp else 24.dp)
        .widthIn(max = if (compact) 358.dp else 460.dp).fillMaxWidth().testTag("addMovieDialog")
    else Modifier.widthIn(max = 480.dp).fillMaxWidth().imePadding()
    EditorSurface(::dismiss, frame, movie = isNew) {
        val scroll = rememberScrollState()
        val match = movieDuplicate
        if (match != null) DuplicateConfirmation(match, ::dismiss, ::save)
        else if (discard || duplicate) {
            DraftDecision(
                stringResource(when {
                    discard -> Res.string.confirm_discard
                    editingWatch -> Res.string.movie_repeat_edit
                    else -> Res.string.repeat_watch
                }),
                stringResource(when {
                    discard -> Res.string.discard
                    editingWatch -> Res.string.save_local
                    else -> Res.string.save_anyway
                }),
                edit = ::dismiss, confirm = if (discard) onDismiss else ::save,
            )
        } else MovieForm(isNew, scroll, saving, !saving && matching?.ready != false && !badPremiere && !yearConflict,
            ::dismiss, ::save) {
            if (!isNew) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (movie != null && !isNew) MovieArt(movie, Modifier.width(48.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(when (mode) {
                            Editor.New -> Res.string.add_movie
                            Editor.Metadata -> Res.string.edit_movie
                            Editor.Watch -> Res.string.record_watch
                            Editor.Edit, Editor.EditToday -> Res.string.edit_watch
                            Editor.Rating -> Res.string.edit_rating
                        }),
                        Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium,
                    )
                    if (!showMetadata) Text(movie?.title.orEmpty(), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!isNew) HorizontalDivider()
            if (isNew && add?.source == null) {
                MovieAddRow(lookup = true, enabled = !saving) { lookup = true }
                source?.let { match ->
                    Text(stringResource(Res.string.metadata_draft_source, match.title, match.externalId),
                        style = MaterialTheme.typography.bodySmall)
                    StitchTextButton({ source = null }, enabled = !saving) {
                        Text(stringResource(Res.string.metadata_unlink))
                    }
                }
            }
            val identity = !isNew || EditCandidateDetails()
            if (isNew) {
                MovieAddFields(titleField, yearField, ratingField, validated && badTitle,
                    (validated && badYear) || yearConflict, validated && badRating,
                    watched, {
                        watched = it
                        if (!it) firstViewing = FirstViewing.Unknown
                    }, !saving, identity)
                if (watched) {
                    FirstViewingChoice(firstViewing, !saving, { firstViewing = it }, firstDate, { firstDate = it },
                        validated && invalidFirstDay)
                    if (validated && invalidFirstDay) ErrorLabel(stringResource(Res.string.date_error), Modifier.testTag("firstViewingError"))
                }
                if (watched && firstViewing == FirstViewing.Unknown) AddRecordHint(MediaKind.MOVIE, true)
                else if (compact && !watched) AddRecordHint(MediaKind.MOVIE)
                if (!compact) DesktopMovieRating(ratingField, !saving, validated && badRating)
                if (validated && badRating) ErrorLabel(stringResource(Res.string.rating_error), Modifier.testTag("movieRatingError"))
            } else if (showMetadata) {
                OutlinedTextField(
                    titleField, Modifier.fillMaxWidth().testTag("movieTitle"),
                    enabled = !saving, label = { Text(stringResource(Res.string.movie_title)) },
                    shape = PanelShape, textStyle = MaterialTheme.typography.bodyMedium, colors = stitchFieldColors(),
                    lineLimits = TextFieldLineLimits.SingleLine, isError = validated && badTitle,
                )
                OutlinedTextField(
                    yearField, Modifier.fillMaxWidth().testTag("movieYear"), enabled = !saving,
                    label = { Text(stringResource(Res.string.release_year)) },
                    shape = PanelShape, textStyle = MaterialTheme.typography.bodyMedium, colors = stitchFieldColors(),
                    lineLimits = TextFieldLineLimits.SingleLine, isError = (validated && badYear) || yearConflict,
                )
            }
            if (showMetadata) {
                if (validated && badTitle) ErrorLabel(stringResource(Res.string.title_error))
                if (validated && badYear) ErrorLabel(stringResource(Res.string.year_error))
                if (yearConflict) ErrorLabel(stringResource(Res.string.movie_year_conflict, checkNotNull(premiereDate).year))
                if (identity) WikiFieldPicker(
                    kind = MediaKind.MOVIE, owner = if (isNew) null else movie?.id, draft = source,
                    enabled = !saving, year = year,
                    targets = listOf(
                        WikiTarget(WikiField.Original, { originalTitle }) { originalTitle = it },
                        WikiTarget(WikiField.Premiere, { premiere }) { premiere = it },
                        WikiTarget(WikiField.Genres, { genres }) { genres = it },
                        WikiTarget(WikiField.Directors, { directors }) { directors = it },
                        WikiTarget(WikiField.Cast, { cast }) { cast = it },
                    ),
                ) { expanded = true }
                if (add?.source == null) {
                    if (isNew) MovieAddRow(lookup = false, enabled = !saving, expanded = expanded) {
                        expanded = !expanded
                    } else StitchTextButton(
                        { expanded = !expanded }, Modifier.testTag("movieInfoToggle"), enabled = !saving,
                    ) {
                        Text(stringResource(if (expanded) Res.string.movie_hide_details else Res.string.movie_show_details))
                        StitchIcon(Glyph.ChevronRight, Modifier.rotate(if (expanded) 90f else 0f))
                    }
                }
                val showDetails = if (add?.source == null) expanded else identity
                if (showDetails) {
                    MovieTextField(originalTitle, { originalTitle = it }, "movieOriginalTitle",
                        stringResource(Res.string.movie_original_title), !saving)
                    StitchTextField(
                        premiere, { premiere = it }, Modifier.fillMaxWidth().testTag("moviePremiere"),
                        enabled = !saving, singleLine = true, isError = badPremiere || yearConflict,
                        label = { Text(stringResource(Res.string.movie_premiere)) },
                        placeholder = { Text(stringResource(Res.string.date_hint)) },
                        supportingText = {
                            Text(stringResource(if (badPremiere) Res.string.movie_premiere_error
                                else Res.string.movie_premiere_hint))
                        },
                    )
                    MovieTextField(genres, { genres = it }, "movieGenres", stringResource(Res.string.movie_genres), !saving)
                    MovieTextField(directors, { directors = it }, "movieDirectors",
                        stringResource(Res.string.movie_directors), !saving)
                    MovieTextField(cast, { cast = it }, "movieCast", stringResource(Res.string.movie_cast), !saving, 2)
                    MovieTextField(synopsis, { synopsis = it }, "movieSynopsis",
                        stringResource(Res.string.movie_synopsis), !saving, 3)
                    MovieTextField(review, { review = it }, "movieReview",
                        stringResource(Res.string.movie_review), !saving, 3)
                    Text(stringResource(Res.string.movie_review_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (badPremiere) ErrorLabel(stringResource(Res.string.movie_premiere_error))
            }
            if (showRating && !isNew) {
                OutlinedTextField(
                    ratingField, Modifier.fillMaxWidth().testTag("movieRating"),
                    enabled = !saving, label = { Text(stringResource(Res.string.rating_range)) },
                    leadingIcon = { StitchIcon(Glyph.Star, tint = MaterialTheme.colorScheme.secondary) },
                    shape = PanelShape, textStyle = MaterialTheme.typography.bodyMedium, colors = stitchFieldColors(),
                    lineLimits = TextFieldLineLimits.SingleLine, isError = validated && badRating,
                )
                if (validated && badRating) ErrorLabel(stringResource(Res.string.rating_error), Modifier.testTag("movieRatingError"))
            }
            if (showWatch) {
                if (!unknown) {
                    StitchTextField(
                        dateText, { dateText = it }, Modifier.fillMaxWidth().testTag("watchDate"),
                        enabled = !saving, label = { Text(stringResource(Res.string.watched_on)) },
                        placeholder = { Text(stringResource(Res.string.date_hint)) },
                        leadingIcon = { StitchIcon(Glyph.Calendar) },
                        isError = validated && badDate, singleLine = true,
                    )
                    if (validated && badDate) ErrorLabel(stringResource(Res.string.date_error))
                }
                StitchChoice(unknown, { unknown = !unknown }, {
                    Text(stringResource(Res.string.unknown_date))
                }, enabled = !saving, modifier = Modifier.testTag("watchUnknownDate"))
                if (movie != null && movie.editions.isNotEmpty()) {
                    EditionChoice(movie, edition, !saving) { edition = it }
                }
                StitchTextField(
                    note, { note = it }, Modifier.fillMaxWidth().testTag("watchNote"),
                    enabled = !saving, label = { Text(stringResource(Res.string.record_note)) },
                    minLines = 2, maxLines = 5,
                )
            }
            if (failed || linked) ErrorLabel(stringResource(if (linked) Res.string.add_linked else Res.string.save_error))
            if (saving) BusyBar(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun MovieTextField(
    value: String, change: (String) -> Unit, tag: String, label: String, enabled: Boolean, lines: Int = 1,
) {
    StitchTextField(
        value, change, Modifier.fillMaxWidth().testTag(tag), enabled = enabled,
        label = { Text(label) }, singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else 6,
    )
}

@Composable
private fun ErrorLabel(message: String, modifier: Modifier = Modifier) {
    Text(message, modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

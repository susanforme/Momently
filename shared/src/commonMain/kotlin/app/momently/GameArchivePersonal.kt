package app.momently

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlin.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private enum class PersonalField(val title: StringResource) {
    Status(Res.string.game_status),
    Rating(Res.string.personal_game_rating),
    Started(Res.string.game_started),
    Finished(Res.string.game_finished),
    Notes(Res.string.personal_game_notes),
}

@Composable
internal fun GameArchivePersonal(library: GameLibrary, game: Game, gallery: ((Screenshot?) -> Unit)?) = key(game.id) {
    val info = game.details
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var initial by rememberSaveable { mutableStateOf("") }
    fun open(field: PersonalField, value: String) {
        initial = value
        editing = field.name
    }
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    Column(Modifier.fillMaxWidth().testTag("gameArchivePersonal"),
        verticalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 24.dp)) {
        Column(Modifier.fillMaxWidth().border(1.dp, colors.outlineVariant, PanelShape)
            .padding(if (compact) 12.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BoardHeading(stringResource(Res.string.personal_game_title))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (maxWidth >= 640.dp * layoutFontScale) 2 else 1,
                    horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PersonalItem(Modifier.weight(1f), PersonalField.Status) {
                        StatusOptions(info.status, "gamePersonalStatus") { open(PersonalField.Status, it.name) }
                    }
                    PersonalItem(Modifier.weight(1f), PersonalField.Rating) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val rating = info.rating
                            if (rating != null) StitchIcon(Glyph.Star, Modifier.size(20.dp), colors.secondary)
                            Text(rating?.let { personalRatingScale.label(it) } ?: stringResource(Res.string.shelf_unrated),
                                Modifier.weight(1f).testTag("gamePersonalRating"),
                                style = if (rating == null) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.headlineMedium)
                            StitchOutlinedButton({ open(PersonalField.Rating, rating?.let(::ratingText).orEmpty()) },
                                Modifier.testTag("gamePersonalAdjust").personalAction(), shape = MaterialTheme.shapes.small,
                                contentPadding = PaddingValues(horizontal = 12.dp)) {
                                Text(stringResource(Res.string.personal_game_adjust), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val pair = maxWidth >= 330.dp * layoutFontScale
                FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (pair) 2 else 1,
                    horizontalArrangement = Arrangement.spacedBy(if (LocalShellCompact.current) 8.dp else 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PersonalItem(Modifier.weight(1f), PersonalField.Started) {
                        PersonalDate(info.startedOn, PersonalField.Started, "gamePersonalStart") { open(PersonalField.Started, it) }
                    }
                    PersonalItem(Modifier.weight(1f), PersonalField.Finished) {
                        PersonalDate(info.completedOn, PersonalField.Finished, "gamePersonalFinish") { open(PersonalField.Finished, it) }
                    }
                }
            }
            HorizontalDivider()
            val editNotes = { open(PersonalField.Notes, info.notes) }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.personal_game_notes), Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    StitchTextButton(editNotes, Modifier.testTag("gamePersonalEditNotes").personalAction(),
                        contentPadding = PaddingValues(0.dp)) {
                        StitchIcon(Glyph.Edit, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(Res.string.personal_game_edit_notes), style = MaterialTheme.typography.labelSmall)
                    }
                }
                Surface(Modifier.fillMaxWidth(), shape = PanelShape, color = colors.surfaceContainerLow) {
                    Text(info.notes.ifBlank { stringResource(Res.string.personal_game_empty_notes) },
                        Modifier.clickable(role = Role.Button, onClick = editNotes).padding(12.dp).testTag("gamePersonalNotes"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (info.notes.isBlank()) colors.onSurfaceVariant else colors.onSurface)
                }
            }
        }
        if (gallery != null) LocalSources.current.store.screenshots?.let {
            GameArchivePersonalMedia(it, game.id, gallery)
        }
    }
    editing?.let { field ->
        PersonalFieldEditor(library, game, PersonalField.valueOf(field), initial) { editing = null }
    }
}

@Composable
private fun PersonalItem(modifier: Modifier, field: PersonalField, content: @Composable () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(field.title), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun Modifier.personalAction() = if (LocalShellCompact.current || layoutFontScale > 1f) this else height(28.dp)

@Composable
private fun StatusOptions(value: GameStatus, tag: String, select: (GameStatus) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        GameStatus.entries.forEach { status ->
            ChoiceChip(value == status, { select(status) }, { Text(status.label(), style = MaterialTheme.typography.labelSmall) },
                Modifier.testTag("$tag-${status.name}").personalAction(),
                selectedContainerColor = MaterialTheme.colorScheme.primary,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
private fun PersonalDate(value: LocalDate?, field: PersonalField, tag: String, edit: (String) -> Unit) {
    val label = stringResource(field.title)
    val date = value?.toString() ?: stringResource(Res.string.personal_game_no_date)
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val today = field == PersonalField.Finished && value == null
    Surface(shape = PanelShape, color = colors.surfaceContainerLow, border = BorderStroke(1.dp, colors.outlineVariant)) {
        FlowRow(Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically,
            maxItemsInEachRow = if (compact) 1 else 2) {
            Row(Modifier.weight(1f).testTag(tag).semantics { contentDescription = "$label · $date" }
                .clickable(role = Role.Button) { edit(value?.toString().orEmpty()) }
                .heightIn(min = if (compact) 48.dp else 36.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(date, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    fontFamily = if (value != null) FontFamily.Monospace else null,
                    color = if (value == null) colors.onSurfaceVariant else colors.onSurface)
                if (!today) StitchIcon(Glyph.Calendar, Modifier.size(16.dp), colors.onSurfaceVariant)
            }
            if (today) StitchTextButton({
                edit(Clock.System.todayIn(TimeZone.currentSystemDefault()).toString())
            }, Modifier.testTag("gamePersonalToday").personalAction(), contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text(stringResource(Res.string.personal_game_today), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun PersonalFieldEditor(
    library: GameLibrary, game: Game, field: PersonalField, initial: String, dismiss: () -> Unit,
) {
    var value by rememberSaveable { mutableStateOf(initial) }
    val info = game.details
    val original = when (field) {
        PersonalField.Status -> info.status.name
        PersonalField.Rating -> info.rating?.let(::ratingText).orEmpty()
        PersonalField.Started -> info.startedOn?.toString().orEmpty()
        PersonalField.Finished -> info.completedOn?.toString().orEmpty()
        PersonalField.Notes -> info.notes
    }
    val dateField = field == PersonalField.Started || field == PersonalField.Finished
    val date = if (dateField && value.isNotBlank()) runCatching { LocalDate.parse(value.trim()) }.getOrNull() else null
    val score = if (field == PersonalField.Rating) parseRating(value.trim()) else null
    val error = when {
        field == PersonalField.Rating && value.isNotBlank() && score == null -> Res.string.rating_error
        dateField && value.isNotBlank() && (date == null || !isValidEventDate(date)) -> Res.string.game_date_error
        field == PersonalField.Started && date != null && info.completedOn?.let { it < date } == true -> Res.string.game_order_error
        field == PersonalField.Finished && date != null && info.startedOn?.let { it > date } == true -> Res.string.game_order_error
        else -> null
    }
    val title = stringResource(field.title)
    EntryDialog(title, dirty = value != original, valid = value != original && error == null, onDismiss = dismiss,
        saveTag = "gamePersonalSave", onSave = {
            // Only update the selected field. A platform import can change other fields while this dialog is open.
            val latest = library.games.first().single { it.id == game.id }.details
            library.saveGame(game.id, when (field) {
                PersonalField.Status -> latest.copy(status = GameStatus.valueOf(value))
                PersonalField.Rating -> latest.copy(rating = score)
                PersonalField.Started -> latest.copy(startedOn = date)
                PersonalField.Finished -> latest.copy(completedOn = date)
                PersonalField.Notes -> latest.copy(notes = value)
            })
        }) {
        Text(info.displayTitle, style = MaterialTheme.typography.titleMedium)
        if (field == PersonalField.Status) {
            StatusOptions(GameStatus.valueOf(value), "gamePersonalChoose") { value = it.name }
        } else {
            if (dateField) Text(stringResource(Res.string.game_date_format), style = MaterialTheme.typography.bodySmall)
            val focus = remember { FocusRequester() }
            StitchTextField(value, { value = it }, Modifier.fillMaxWidth().testTag("gamePersonalInput").focusRequester(focus),
                singleLine = field != PersonalField.Notes, minLines = if (field == PersonalField.Notes) 4 else 1,
                label = { Text(if (field == PersonalField.Rating) stringResource(Res.string.rating_range) else title) },
                isError = error != null)
            if (error != null) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
            LaunchedEffect(Unit) { focus.requestFocus() }
        }
    }
}

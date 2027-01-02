package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * Leave the title and actions in place while the user edits optional details.
 * With a short keyboard viewport the complete form scrolls as a single unit.
 */
@Composable
internal fun MovieForm(
    adding: Boolean, scroll: ScrollState, saving: Boolean, canSave: Boolean,
    dismiss: () -> Unit, save: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    val add = LocalAddDraft.current
    if (add != null) {
        AddForm(add, canSave, saving, "save", dismiss, save, content)
        return
    }
    if (!adding) {
        Column(Modifier.stitchVerticalScroll(scroll).padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
            content()
            StitchButton(save, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("save"), shape = MovieCorner,
                enabled = canSave) { Text(stringResource(Res.string.save_local)) }
            StitchTextButton(dismiss, Modifier.fillMaxWidth().testTag("cancelEntry"), enabled = !saving) {
                Text(stringResource(Res.string.cancel_label))
            }
        }
        return
    }

    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val horizontal = if (compact) 16.dp else 24.dp
    val gap = 16.dp
    val title = stringResource(Res.string.add_movie)
    val close = stringResource(Res.string.film_add_close)
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("movieForm").semantics { paneTitle = title }) {
        val room = maxHeight
        val pinned = room >= 310.dp * layoutFontScale
        val stack = maxWidth < 254.dp * layoutFontScale
        val frame = if (pinned) Modifier.heightIn(max = room) else Modifier
        Column(Modifier.stitchVerticalScroll(if (pinned) rememberScrollState() else scroll).then(frame)) {
            Row(Modifier.fillMaxWidth().padding(start = horizontal, end = 12.dp,
                top = if (compact) 6.dp else 12.dp, bottom = if (compact) 6.dp else 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                StitchIconButton(dismiss, Modifier.size(if (compact) 48.dp else 40.dp).testTag("closeAddMovie")
                    .semantics { contentDescription = close }, enabled = !saving) {
                    StitchIcon(Glyph.Close)
                }
            }
            HorizontalDivider()
            val body = if (pinned) Modifier.weight(1f, fill = false).stitchVerticalScroll(scroll) else Modifier
            Column(body.fillMaxWidth().padding(horizontal = horizontal, vertical = gap),
                verticalArrangement = Arrangement.spacedBy(gap), content = content)
            HorizontalDivider()
            val action = Modifier.heightIn(min = if (compact) 48.dp else 36.dp)
            val padding = PaddingValues(horizontal = if (compact) 8.dp else 16.dp, vertical = 8.dp)
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = if (compact) 8.dp else 16.dp),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val width = when {
                    stack -> Modifier.fillMaxWidth()
                    compact -> Modifier.weight(1f)
                    else -> Modifier
                }
                StitchOutlinedButton(dismiss, width.then(action).testTag("cancelEntry"), enabled = !saving,
                    shape = PanelShape, border = BorderStroke(1.dp, colors.outlineVariant), contentPadding = padding) {
                    Text(stringResource(Res.string.cancel_label), style = MaterialTheme.typography.labelMedium)
                }
                StitchButton(save, width.then(action).testTag("save"), enabled = canSave, shape = PanelShape,
                    contentPadding = padding) {
                    Text(stringResource(Res.string.save_local), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
internal fun MovieAddRow(lookup: Boolean, enabled: Boolean, expanded: Boolean = false, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val label = stringResource(when {
        lookup -> Res.string.metadata_movie_lookup
        expanded -> Res.string.movie_hide_details
        else -> Res.string.movie_show_details
    })
    val decoration = if (lookup) Modifier.background(colors.surfaceContainerLow)
        else Modifier.border(1.dp, colors.outlineVariant, PanelShape)
    Row(Modifier.fillMaxWidth().testTag(if (lookup) "movieLookup" else "movieInfoToggle")
        .clip(PanelShape).then(decoration).clickable(enabled, role = Role.Button, onClick = action)
        .heightIn(min = if (compact) 48.dp else 40.dp)
        .padding(horizontal = if (compact) 12.dp else 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StitchIcon(if (lookup) Glyph.Search else Glyph.Edit, Modifier.size(18.dp), colors.onSurfaceVariant)
        Text(label, Modifier.weight(1f), style = if (lookup) MaterialTheme.typography.bodyMedium
            else MaterialTheme.typography.labelLarge)
        if ((!compact || lookup) && layoutFontScale <= 1.1f) {
            Text(stringResource(if (lookup) Res.string.film_choose_match else Res.string.film_details_hint),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp).rotate(if (expanded) 90f else 0f), colors.onSurfaceVariant)
    }
}

@Composable
internal fun MovieAddFields(
    title: TextFieldState, year: TextFieldState, rating: TextFieldState,
    invalidTitle: Boolean, invalidYear: Boolean, invalidRating: Boolean,
    watched: Boolean, choose: (Boolean) -> Unit, enabled: Boolean, showIdentity: Boolean,
) {
    val compact = LocalShellCompact.current
    val showFields = showIdentity || invalidTitle || invalidYear
    val titleFocus = remember { FocusRequester() }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = maxWidth < 272.dp * layoutFontScale
        val stackStatus = compact || stack
        val yearWidth = if (compact) 96.dp else 116.dp
        val gap = 16.dp
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            // Keep each field's identity and current editing selection across window resizing.
            if (showFields) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(gap)) {
                MovieInput(title, stringResource(Res.string.movie_title), stringResource(Res.string.film_enter_title),
                    "movieTitle", enabled, invalidTitle, KeyboardType.Text,
                    if (stack) Modifier.fillMaxWidth() else Modifier.weight(1f), Modifier.focusRequester(titleFocus))
                MovieInput(year, stringResource(if (compact) Res.string.film_year else Res.string.film_year_optional),
                    "2024", "movieYear", enabled, invalidYear, KeyboardType.Number,
                    if (stack) Modifier.fillMaxWidth() else Modifier.width(yearWidth))
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(gap)) {
                Column(if (stackStatus) Modifier.fillMaxWidth() else Modifier.widthIn(max = 196.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(Res.string.choose_status), style = MaterialTheme.typography.labelMedium)
                    MovieStatusChoice(watched, enabled, choose = choose)
                }
                if (compact) MovieInput(rating, stringResource(Res.string.film_rating_optional), "0 – 10",
                    "movieRating", enabled, invalidRating, KeyboardType.Decimal,
                    if (stackStatus) Modifier.fillMaxWidth() else Modifier.weight(1f))
            }
        }
    }
    if (!compact && showFields) LaunchedEffect(Unit) {
        withFrameNanos { }
        titleFocus.requestFocus()
    }
}


internal enum class FirstViewing { Today, Other, Unknown }

@Composable
internal fun FirstViewingChoice(
    choice: FirstViewing, enabled: Boolean, select: (FirstViewing) -> Unit,
    date: String, change: (String) -> Unit, invalid: Boolean,
) {
    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically) {
        if (!LocalShellCompact.current) Text(stringResource(Res.string.watched_on), style = MaterialTheme.typography.labelMedium)
        FirstViewing.entries.forEach { option ->
            val label = when (option) {
                FirstViewing.Today -> Res.string.film_today
                FirstViewing.Other -> Res.string.movie_other_date
                FirstViewing.Unknown -> Res.string.unknown_date
            }
            StitchChoice(choice == option, { select(option) }, { Text(stringResource(label)) },
                Modifier.testTag("firstViewing" + option.name), enabled = enabled)
        }
    }
    if (choice == FirstViewing.Other) {
        StitchTextField(date, change, Modifier.fillMaxWidth().testTag("firstViewingDate"),
            enabled = enabled, label = { Text(stringResource(Res.string.watched_on)) },
            placeholder = { Text(stringResource(Res.string.date_hint)) }, singleLine = true, isError = invalid)
    }
}

@Composable
internal fun MovieStatusChoice(watched: Boolean, enabled: Boolean, inDetails: Boolean = false, choose: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val shape = MaterialTheme.shapes.small
    val stretch = inDetails || compact
    Row(Modifier.selectableGroup().background(colors.surfaceContainerLow, PanelShape).padding(2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        for (seen in listOf(false, true)) {
            val active = watched == seen
            val fill = if (active) Modifier.shadow(1.dp, shape).background(colors.surfaceContainerLowest) else Modifier
            Box(Modifier.weight(1f, fill = stretch).then(fill).clip(shape)
                .testTag(when {
                    !seen -> "movieWatchlist"
                    inDetails -> "movieSeen"
                    else -> "movieWatched"
                })
                .selectable(active, enabled, role = Role.RadioButton) { choose(seen) }
                .heightIn(min = if (compact) 48.dp else 36.dp)
                .padding(horizontal = if (compact) 12.dp else 14.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center) {
                Text(stringResource(if (seen) Res.string.filter_watched else Res.string.filter_later),
                    color = if (active) colors.onSurface else colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun DesktopMovieRating(rating: TextFieldState, enabled: Boolean, invalid: Boolean) {
    HorizontalDivider()
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.my_rating), style = MaterialTheme.typography.labelMedium)
        MovieInput(rating, "", stringResource(Res.string.shelf_unrated), "movieRating", enabled, invalid,
            KeyboardType.Decimal, Modifier.width(144.dp * layoutFontScale))
    }
    HorizontalDivider()
}

@Composable
private fun MovieInput(
    state: TextFieldState, label: String, hint: String, tag: String, enabled: Boolean, invalid: Boolean,
    keyboard: KeyboardType, container: Modifier, field: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val rating = keyboard == KeyboardType.Decimal
    val numeric = keyboard != KeyboardType.Text
    val style = if (numeric) MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
        else MaterialTheme.typography.bodyMedium
    var focused by remember { mutableStateOf(false) }
    val outline = if (invalid) colors.error else colors.outlineVariant
    Column(container, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.labelMedium,
            color = if (numeric) colors.onSurfaceVariant else colors.onSurface)
        val name = if (rating) stringResource(Res.string.rating_range) else label
        BasicTextField(state, modifier = field.fillMaxWidth().testTag(tag).semantics { contentDescription = name }
            .onFocusChanged { focused = it.isFocused }
            .then(if (focused) Modifier.background(colors.focusFill, PanelShape) else Modifier)
            .border(1.dp, outline, PanelShape),
            enabled = enabled, textStyle = style.copy(color = colors.onSurface), cursorBrush = SolidColor(colors.primary),
            lineLimits = TextFieldLineLimits.SingleLine, keyboardOptions = KeyboardOptions(
                keyboardType = keyboard, imeAction = if (rating) ImeAction.Done else ImeAction.Next,
            ),
            decorator = { input ->
                Row(Modifier.heightIn(min = if (compact) 48.dp else if (rating) 36.dp else 40.dp)
                    .padding(horizontal = if (rating && compact) 10.dp else 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (rating) StitchIcon(Glyph.Star, Modifier.size(if (compact) 16.dp else 18.dp), colors.secondary)
                    Box(Modifier.weight(1f)) {
                        if (state.text.isEmpty()) Text(hint, style = style, color = colors.onSurfaceVariant, maxLines = 1)
                        input()
                    }
                    if (rating && !compact) Text("/ 10", style = style, color = colors.onSurfaceVariant)
                }
            })
    }
}

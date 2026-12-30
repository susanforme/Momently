package app.momently

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

private val ControlShape = RoundedCornerShape(12.dp)

@Composable
internal fun CollectionAdd(label: String, tag: String, onAdd: () -> Unit, modifier: Modifier = Modifier) {
    val compact = LocalShellCompact.current
    val size = if (compact) 44.dp else 32.dp
    Button(
        onClick = onAdd,
        modifier = modifier.testTag(tag).then(if (layoutFontScale > 1f) Modifier.heightIn(min = size) else Modifier.height(size)),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = if (compact) 12.dp else 8.dp),
        shape = ControlShape,
    ) {
        StitchIcon(Glyph.Plus, Modifier.size(if (compact) 18.dp else 16.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun CollectionBar(
    title: String,
    compact: Boolean,
    empty: Boolean,
    grid: Boolean,
    onGrid: (Boolean) -> Unit,
    onHistory: (() -> Unit)?,
    addLabel: String,
    addTag: String,
    onAdd: () -> Unit,
    gridLabel: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val scale = layoutFontScale
    val controlSize = if (compact || scale > 1f) 48.dp else 32.dp
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, Modifier.align(Alignment.CenterVertically).semantics { heading() },
            style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Row(
            Modifier.align(Alignment.CenterVertically).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onHistory != null) {
                val label = stringResource(Res.string.shelf_history)
                IconButton(onHistory, Modifier.size(controlSize).testTag("timeline").semantics { contentDescription = label }) {
                    StitchIcon(Glyph.Clock)
                }
            }
            if (!empty) {
                val organize = LocalOrganize.current
                val manage = @Composable {
                    if (organize != null) {
                        TextButton({ organize(false) }, Modifier.heightIn(min = controlSize).testTag("libraryManage"),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                            Text(stringResource(Res.string.manage_select), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                val tag = if (onHistory != null) "movie" else "entry"
                val wall = gridLabel ?: stringResource(Res.string.shelves_grid)
                val list = stringResource(Res.string.shelves_list)
                if (compact) {
                    val target = stringResource(Res.string.film_switch_view, if (grid) list else wall)
                    IconButton({ onGrid(!grid) }, Modifier.size(controlSize)
                        .testTag(tag + if (grid) "List" else "Grid")
                        .semantics { contentDescription = target }) {
                        StitchIcon(if (grid) Glyph.Grid else Glyph.List, Modifier.size(20.dp), colors.onSurfaceVariant)
                    }
                    manage()
                } else {
                    manage()
                    Row(Modifier.clip(ControlShape).background(colors.surfaceContainerLow).padding(2.dp)) {
                        for (tile in listOf(true, false)) {
                            val selected = grid == tile
                            val label = if (tile) wall else list
                            val iconsOnly = scale > 1.2f
                            val tileSize = if (scale > 1f) Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                else Modifier.height(24.dp)
                            Surface(
                                selected = selected, onClick = { onGrid(tile) },
                                modifier = tileSize.testTag(tag + if (tile) "Grid" else "List")
                                    .semantics { if (iconsOnly) contentDescription = label },
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) colors.surfaceContainerLowest else colors.surfaceContainerLow,
                                contentColor = if (selected) colors.onSurface else colors.onSurfaceVariant,
                                shadowElevation = if (selected) 1.dp else 0.dp,
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                                ) {
                                    StitchIcon(if (tile) Glyph.Grid else Glyph.List, Modifier.size(16.dp))
                                    if (!iconsOnly) {
                                        Spacer(Modifier.width(4.dp))
                                        Text(label, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
                if (!compact) CollectionAdd(addLabel, addTag, onAdd)
            }
        }
    }
}

@Composable
internal fun CollectionSearch(
    compact: Boolean,
    fieldState: TextFieldState,
    focus: FocusRequester,
    placeholder: String,
    searchTag: String,
    filterLabels: List<String>,
    filterTags: List<String>,
    filter: Set<Int>,
    onFilter: (Int) -> Unit,
    orderLabels: List<String>,
    order: Int,
    onOrder: (Int) -> Unit,
    directFilters: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val field = @Composable { modifier: Modifier ->
        var focused by remember { mutableStateOf(false) }
        val query = fieldState.text
        BasicTextField(
            fieldState, modifier
                .focusRequester(focus).onFocusChanged { focused = it.isFocused }.testTag(searchTag)
                .semantics { contentDescription = placeholder }
                .clip(ControlShape).background(colors.surfaceContainerLow)
                .then(if (focused) Modifier.border(1.dp, colors.primary, ControlShape) else Modifier),
            textStyle = (if (compact || directFilters) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall).copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary), lineLimits = TextFieldLineLimits.SingleLine,
            decorator = { text ->
                Row(
                    Modifier.heightIn(min = if (compact) 48.dp else 36.dp).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StitchIcon(Glyph.Search, Modifier.size(18.dp), colors.onSurfaceVariant)
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Text(placeholder, color = colors.onSurfaceVariant, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        text()
                    }
                    if (query.isNotEmpty()) {
                        val clear = stringResource(Res.string.shelves_clear_query)
                        IconButton({ fieldState.clearText(); focus.requestFocus() }, Modifier.size(if (compact) 48.dp else 36.dp).testTag(searchTag + "Clear")
                            .semantics { contentDescription = clear }) {
                            StitchIcon(Glyph.Close, Modifier.size(if (compact) 20.dp else 16.dp))
                        }
                    }
                }
            }
        )
    }
    val filters = @Composable { modifier: Modifier, narrow: Boolean ->
        val height = if (compact) 48.dp else 36.dp
        val label = stringResource(Res.string.shelves_filter)
        val menuTag = searchTag + "Filter"
        val description = stringResource(Res.string.shelf_filter_count, filter.size)
        val iconsOnly = directFilters || layoutFontScale > 1.25f || narrow
        var chooseFilter by remember { mutableStateOf(false) }
        var chooseOrder by remember { mutableStateOf(false) }
        // Only the chip strip scrolls. Filter and sort remain reachable with long labels.
        Row(
            modifier, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (directFilters) 4.dp else 8.dp),
        ) {
            val visible = when {
                directFilters -> filterLabels.indices.drop(1)
                filter.isEmpty() -> listOf(0)
                else -> filter.sorted()
            }
            Row(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (index in visible) {
                    val text = filterLabels[index]
                    val active = index in filter
                    val remove = stringResource(Res.string.shelf_remove_filter, text)
                    Surface(
                        selected = active || index == 0, onClick = {
                            if (index == 0) chooseFilter = true else onFilter(index)
                        },
                        modifier = Modifier.testTag(filterTags[index]).semantics {
                            if (active) contentDescription = remove
                        },
                        shape = RoundedCornerShape(50),
                        color = if (directFilters && active) colors.primary else colors.surfaceContainerLow,
                        contentColor = when {
                            directFilters && active -> colors.onPrimary
                            directFilters -> colors.onSurfaceVariant
                            else -> colors.onSurface
                        },
                    ) {
                        Row(Modifier.heightIn(min = height).padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(text, style = MaterialTheme.typography.labelMedium)
                            if (!directFilters && active) StitchIcon(Glyph.Close, Modifier.size(14.dp), colors.onSurfaceVariant)
                        }
                    }
                }
            }
            Box {
                val action = Modifier.testTag(menuTag).semantics { contentDescription = description }
                if (iconsOnly) {
                    IconButton({ chooseFilter = true }, action.size(if (compact) 48.dp else 36.dp)) {
                        StitchIcon(Glyph.Filter, Modifier.size(18.dp), if (filter.isEmpty()) colors.onSurfaceVariant else colors.primary)
                    }
                } else {
                    ToolbarPill(if (filter.size > 1) "$label · " + filter.size else label, Glyph.Filter, height, action) {
                        chooseFilter = true
                    }
                }
                DropdownMenu(chooseFilter, { chooseFilter = false }) {
                    filterLabels.forEachIndexed { index, text ->
                        val active = if (index == 0) filter.isEmpty() else index in filter
                        val tag = if (index in visible) menuTag + "Option" + index else filterTags[index]
                        DropdownMenuItem(
                            text = { Text(text) },
                            modifier = Modifier.testTag(tag).semantics { selected = active },
                            trailingIcon = { if (active) StitchIcon(Glyph.Check) },
                            onClick = { chooseFilter = false; onFilter(index) },
                        )
                    }
                }
            }
            if (orderLabels.isNotEmpty()) Box {
                val sortLabel = stringResource(Res.string.shelves_sort, orderLabels[order])
                val sort = Modifier.testTag(searchTag + "Sort").semantics { contentDescription = sortLabel }
                if (iconsOnly) {
                    IconButton({ chooseOrder = true }, sort.size(if (compact) 48.dp else 36.dp)) {
                        StitchIcon(Glyph.Sort, Modifier.size(18.dp), colors.onSurfaceVariant)
                    }
                } else {
                    ToolbarPill(orderLabels[order], Glyph.Sort, height, sort) { chooseOrder = true }
                }
                DropdownMenu(chooseOrder, { chooseOrder = false }) {
                    orderLabels.forEachIndexed { index, text ->
                        DropdownMenuItem(
                            text = { Text(text) },
                            modifier = Modifier.testTag(searchTag + "Order" + index).semantics { selected = order == index },
                            trailingIcon = { if (order == index) StitchIcon(Glyph.Check) },
                            onClick = { chooseOrder = false; onOrder(index) },
                        )
                    }
                }
            }
        }
    }
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (compact || maxWidth < 580.dp || layoutFontScale > 1.25f) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    field(Modifier.fillMaxWidth())
                    filters(Modifier.fillMaxWidth(), this@BoxWithConstraints.maxWidth < 330.dp * layoutFontScale)
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (directFilters) Arrangement.SpaceBetween else Arrangement.spacedBy(8.dp)) {
                    if (directFilters) {
                        field(Modifier.weight(1f, fill = false).padding(end = 12.dp).widthIn(max = 320.dp))
                        filters(Modifier.widthIn(max = this@BoxWithConstraints.maxWidth * .6f), false)
                    } else {
                        field(Modifier.weight(1f))
                        filters(Modifier.widthIn(max = this@BoxWithConstraints.maxWidth * .68f), false)
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolbarPill(text: String, icon: Glyph, height: Dp, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, modifier = modifier, shape = RoundedCornerShape(50),
        color = colors.surfaceContainerLowest, contentColor = colors.onSurfaceVariant,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(Modifier.heightIn(min = height).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StitchIcon(icon, Modifier.size(16.dp))
            Text(text, style = MaterialTheme.typography.labelMedium)
        }
    }
}

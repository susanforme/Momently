package app.momently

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
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

private val ControlShape = RoundedCornerShape(12.dp)

@Composable
internal fun CollectionAdd(label: String, tag: String, onAdd: () -> Unit, modifier: Modifier = Modifier) {
    val compact = LocalShellCompact.current
    val size = if (compact) 44.dp else 32.dp
    StitchButton(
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
    platformImport: GameImportAction? = null,
    gameSearch: (() -> Unit)? = null,
    titleContent: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val scale = layoutFontScale
    val controlSize = if (compact || scale > 1f) 48.dp else 32.dp
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (titleContent != null) Box(Modifier.align(Alignment.CenterVertically)) { titleContent() }
        else Text(title, Modifier.align(Alignment.CenterVertically).semantics { heading() },
            style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Row(
            Modifier.align(Alignment.CenterVertically).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (compact && gameSearch != null) CompactDetailSearch()
            if (onHistory != null && empty) {
                val label = stringResource(Res.string.shelf_history)
                StitchIconButton(onHistory, Modifier.size(controlSize).testTag("timeline").semantics { contentDescription = label }) {
                    StitchIcon(Glyph.Clock)
                }
            }
            if (!compact && platformImport != null) {
                StitchOutlinedButton(platformImport.launch, Modifier.then(if (scale > 1f) Modifier.heightIn(min = controlSize) else Modifier.height(controlSize))
                    .testTag("platformImport").gameToolLauncher(),
                    shape = ControlShape, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                    StitchIcon(Glyph.Download, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(if (platformImport.hasSavedAccount) Res.string.store_check else Res.string.store_entry),
                        style = MaterialTheme.typography.labelMedium)
                }
            }
            if (!empty) {
                val organize = LocalOrganize.current
                val manage = @Composable {
                    if (organize != null) {
                        StitchTextButton({ organize(false) }, Modifier.heightIn(min = controlSize).testTag("libraryManage"),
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
                    StitchIconButton({ onGrid(!grid) }, Modifier.size(controlSize)
                        .testTag(tag + if (grid) "List" else "Grid")
                        .semantics { contentDescription = target }) {
                        StitchIcon(if (grid) Glyph.Grid else Glyph.List, Modifier.size(20.dp))
                    }
                    if (gameSearch != null) {
                        GameShelfActions(gameSearch, onAdd.takeIf { platformImport != null }, organize)
                    } else manage()
                } else {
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
private fun GameShelfActions(search: () -> Unit, add: (() -> Unit)?, organize: ((Boolean) -> Unit)?) {
    var expanded by remember { mutableStateOf(false) }
    val more = stringResource(Res.string.film_more)
    Box {
        StitchIconButton({ expanded = true }, Modifier.size(48.dp).testTag("gameShelfActions")
            .semantics { contentDescription = more }) { StitchIcon(Glyph.More, Modifier.size(20.dp)) }
        StitchMenu(expanded, { expanded = false }) {
            StitchMenuItem(
                text = { Text(stringResource(Res.string.shelves_game_search)) },
                leadingIcon = { StitchIcon(Glyph.Search) },
                modifier = Modifier.testTag("gameShelfFind"), onClick = { expanded = false; search() },
            )
            if (add != null) StitchMenuItem(
                text = { Text(stringResource(Res.string.game_add)) },
                leadingIcon = { StitchIcon(Glyph.Plus) },
                modifier = Modifier.testTag("addEntry"), onClick = { expanded = false; add() },
            )
            if (organize != null) StitchMenuItem(
                text = { Text(stringResource(Res.string.manage_select)) },
                leadingIcon = { StitchIcon(Glyph.Check) },
                modifier = Modifier.testTag("libraryManage"), onClick = { expanded = false; organize(false) },
            )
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
    filters: List<ShelfFilter<*>>,
    filterTags: List<String>,
    filter: Set<Int>,
    onFilter: (Int) -> Unit,
    orderLabels: List<String>,
    order: Int,
    onOrder: (Int) -> Unit,
    directFilters: Boolean = false,
    searchVisible: Boolean = true,
    closeSearch: (() -> Unit)? = null,
    history: (() -> Unit)? = null,
    sortInFilter: Boolean = false,
    quickFilterCount: Int = filters.size,
) {
    val colors = MaterialTheme.colorScheme
    val scene = LocalThemeScene.current
    val field = @Composable { modifier: Modifier ->
        var focused by remember { mutableStateOf(false) }
        val query = fieldState.text
        BasicTextField(
            fieldState, modifier
                .focusRequester(focus).onFocusChanged { focused = it.isFocused }.testTag(searchTag)
                .semantics { contentDescription = placeholder }
                .clip(ControlShape).then(
                    if (scene == null) Modifier.background(if (focused) colors.focusFill else colors.surfaceContainerLow)
                    else Modifier.background(scene.controlFill)
                        .border(1.dp, if (focused) scene.accent else colors.outlineVariant, ControlShape)
                ),
            textStyle = (MaterialTheme.typography.bodyMedium).copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary), lineLimits = TextFieldLineLimits.SingleLine,
            decorator = { text ->
                Row(
                    Modifier.heightIn(min = if (compact) 40.dp else 36.dp).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StitchIcon(Glyph.Search, Modifier.size(18.dp), colors.onSurfaceVariant)
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Text(placeholder, color = colors.onSurfaceVariant, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium)
                        text()
                    }
                    if (query.isNotEmpty()) {
                        val clear = stringResource(Res.string.shelves_clear_query)
                        StitchIconButton({ fieldState.clearText(); focus.requestFocus() }, Modifier.size(if (compact) 48.dp else 36.dp).testTag(searchTag + "Clear")
                            .semantics { contentDescription = clear }) {
                            StitchIcon(Glyph.Close, Modifier.size(if (compact) 20.dp else 16.dp))
                        }
                    } else if (closeSearch != null) {
                        val close = stringResource(Res.string.metadata_close)
                        StitchIconButton(closeSearch, Modifier.size(48.dp).testTag(searchTag + "Close")
                            .semantics { contentDescription = close }) {
                            StitchIcon(Glyph.Close, Modifier.size(20.dp))
                        }
                    }
                }
            }
        )
    }
    val filterLabels = listOf(stringResource(Res.string.filter_all)) + filters.map { it.label }
    val filterControls = @Composable { modifier: Modifier, narrow: Boolean ->
        val height = if (directFilters) 32.dp else if (compact) 28.dp else 36.dp
        val menuTag = searchTag + "Filter"
        val description = stringResource(Res.string.shelf_filter_count, filter.size)
        val iconsOnly = directFilters || layoutFontScale > 1.25f || narrow
        // Only the chip strip scrolls. Filter and sort remain reachable with long labels.
        Row(
            modifier, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (directFilters) 4.dp else 8.dp),
        ) {
            val visible = when {
                directFilters -> filterLabels.indices.drop(1).filter { it <= quickFilterCount || it in filter }
                else -> filter.sorted()
            }
            if (visible.isNotEmpty()) Row(Modifier.weight(1f, fill = compact && sortInFilter).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(if (directFilters) 4.dp else 8.dp)) {
                for (index in visible) {
                    val text = filterLabels[index]
                    val active = index in filter
                    val remove = stringResource(Res.string.shelf_remove_filter, text)
                    Surface(
                        selected = active, onClick = { onFilter(index) },
                        modifier = Modifier.testTag(filterTags[index]).semantics {
                            if (active) contentDescription = remove
                        },
                        shape = RoundedCornerShape(50),
                        color = when {
                            directFilters && active -> colors.primary
                            active -> scene?.selected ?: colors.surfaceContainerLow
                            else -> colors.surfaceContainerLow
                        },
                        contentColor = when {
                            directFilters && active -> colors.onPrimary
                            directFilters -> colors.onSurfaceVariant
                            else -> colors.onSurface
                        },
                    ) {
                        Row(Modifier.heightIn(min = height).padding(start = 12.dp, end = if (directFilters) 12.dp else 8.dp,
                            top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(text, style = MaterialTheme.typography.labelMedium)
                            if (!directFilters && active) StitchIcon(Glyph.Close, Modifier.size(14.dp), colors.onSurfaceVariant)
                        }
                    }
                }
            }
            // Group by meaning without changing the saved indices or the order of the quick chips.
            val (platforms, others) = (1..filters.size).partition { filters[it - 1].facet == ShelfFacet.Platform }
            val (states, flags) = others.partition { filters[it - 1].facet == ShelfFacet.Status }
            val indices = listOf(0) + states + flags + platforms
            val label = if (filter.size > 1) description else stringResource(
                Res.string.select_filter_value, filterLabels[filter.firstOrNull() ?: 0])
            val filterName = if (compact && platforms.isNotEmpty()) Res.string.duplicate_platform else Res.string.shelves_filter
            val organize = LocalOrganize.current.takeUnless { compact }
            val options = indices.map { index ->
                val tag = if (index in visible) menuTag + "Option" + index else filterTags[index]
                SelectOption(filterLabels[index], tag, if (index == 0) filter.isEmpty() else index in filter,
                    dividerBefore = index == states.firstOrNull() || index == flags.firstOrNull() || index == platforms.firstOrNull())
            }
            val orders = orderLabels.mapIndexed { index, text ->
                val name = if (sortInFilter) stringResource(Res.string.shelves_sort, text) else text
                SelectOption(name, searchTag + "Order" + index, order == index, dividerBefore = sortInFilter && index == 0)
            }
            val choices = if (sortInFilter) options + orders else options
            val actions = if (organize == null) choices else choices +
                SelectOption(stringResource(Res.string.manage_select), "libraryManage", false, dividerBefore = true)
            StitchSelect(stringResource(filterName), menuTag, actions, icon = Glyph.Settings,
                description = label, iconOnly = iconsOnly && visible.isNotEmpty(), compact = compact, shelfPill = true) {
                when {
                    it < indices.size -> onFilter(indices[it])
                    it < choices.size -> onOrder(it - indices.size)
                    else -> organize?.invoke(false)
                }
            }
            if (orders.isNotEmpty() && !sortInFilter) {
                val items = if (history == null) orders else orders +
                    SelectOption(stringResource(Res.string.shelf_history), "timeline", false, dividerBefore = true)
                StitchSelect(orderLabels[order], searchTag + "Sort", items, icon = Glyph.Sort,
                    iconOnly = iconsOnly, compact = compact, shelfPill = true,
                    description = stringResource(Res.string.shelves_sort, orderLabels[order])) {
                    if (it < orders.size) onOrder(it) else history?.invoke()
                }
            }
        }
    }
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (compact || maxWidth < 580.dp || layoutFontScale > 1.25f) {
                val spacing = when {
                    !compact -> 12.dp
                    scene != null && !directFilters -> 2.dp
                    else -> 4.dp
                }
                Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
                    if (searchVisible) field(Modifier.fillMaxWidth())
                    filterControls(Modifier.fillMaxWidth(), this@BoxWithConstraints.maxWidth < 350.dp * layoutFontScale)
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (directFilters) Arrangement.SpaceBetween else Arrangement.spacedBy(8.dp)) {
                    if (directFilters) {
                        field(Modifier.weight(1f, fill = false).padding(end = 12.dp).widthIn(max = 320.dp))
                        filterControls(Modifier.widthIn(max = this@BoxWithConstraints.maxWidth * .6f), false)
                    } else {
                        field(Modifier.weight(1f))
                        filterControls(Modifier.widthIn(max = this@BoxWithConstraints.maxWidth * .68f), false)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SavedStoreStrip(check: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = check, modifier = Modifier.fillMaxWidth().testTag("storeCheckUpdates"),
        color = colors.surfaceContainerLow, shape = ControlShape) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StitchIcon(Glyph.Download, Modifier.size(18.dp))
            Text(stringResource(Res.string.v2_game_prepared), Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall)
            Text(stringResource(Res.string.store_check), Modifier.widthIn(max = 130.dp)
                .background(colors.primary, MaterialTheme.shapes.medium).padding(horizontal = 10.dp, vertical = 6.dp),
                color = colors.onPrimary, style = MaterialTheme.typography.labelSmall)
        }
    }
}

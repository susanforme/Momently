package app.momently

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.momently.media.MediaKind
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

private val categories = listOf(MediaKind.GAME, MediaKind.MOVIE, MediaKind.SERIES, MediaKind.MUSIC)

private val MediaKind.tabTag: String
    get() = when (this) {
        MediaKind.MOVIE -> "categoryMovies"
        MediaKind.GAME -> "categoryGames"
        MediaKind.SERIES -> "categorySeries"
        MediaKind.MUSIC -> "categoryMusic"
    }

internal val MediaKind.icon: Glyph
    get() = when (this) {
        MediaKind.MOVIE -> Glyph.Movie
        MediaKind.GAME -> Glyph.Game
        MediaKind.SERIES -> Glyph.Series
        MediaKind.MUSIC -> Glyph.Music
    }

private val ShellPage.icon: Glyph
    get() = when (this) {
        ShellPage.Library -> Glyph.Grid
        ShellPage.Stats -> Glyph.Stats
        ShellPage.Settings -> Glyph.Settings
    }

private val ShellPage.tag: String
    get() = when (this) {
        ShellPage.Library -> "libraryModules"
        ShellPage.Stats -> "libraryStats"
        ShellPage.Settings -> "librarySettings"
    }

@Composable
private fun ShellPage.label() = stringResource(
    when (this) {
        ShellPage.Library -> Res.string.shell_modules
        ShellPage.Stats -> Res.string.overview_dashboard
        ShellPage.Settings -> Res.string.shell_settings
    },
)

@Composable
internal fun ShellButton(icon: Glyph, label: String, tag: String, onClick: () -> Unit) {
    StitchIconButton(onClick, Modifier.size(48.dp).semantics { contentDescription = label }.testTag(tag)) {
        StitchIcon(icon)
    }
}

@Composable
internal fun ShellRail(
    page: ShellPage,
    current: MediaKind,
    firstTab: FocusRequester,
    visit: (ShellPage) -> Unit,
    select: (MediaKind) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.width(192.dp).fillMaxHeight().background(LocalThemeScene.current?.rail ?: colors.surface)) {
        Column(
            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(12.dp).selectableGroup(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                categories.forEach { kind ->
                    RailItem(
                        kind.icon, kind.label(), page == ShellPage.Library && current == kind,
                        Modifier.testTag(kind.tabTag).then(if (kind == current) Modifier.focusRequester(firstTab) else Modifier),
                    ) { select(kind) }
                }
            }
            Column(Modifier.padding(top = 16.dp)) {
                HorizontalDivider()
                Text(
                    stringResource(Res.string.shell_general), Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (item in listOf(ShellPage.Stats, ShellPage.Settings)) {
                        RailItem(item.icon, item.label(), item == page,
                            Modifier.testTag(item.tag)) { visit(item) }
                    }
                }
            }
        }
        VerticalDivider()
    }
}

@Composable
private fun RailItem(icon: Glyph, label: String, active: Boolean, modifier: Modifier, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val fill = when {
        pressed -> colors.surfaceContainerHigh
        focused -> colors.focusFill
        active -> LocalThemeScene.current?.selected ?: colors.surfaceContainerLow
        hovered -> colors.surfaceContainerLow
        else -> Color.Transparent
    }
    val ink = when {
        active -> LocalThemeScene.current?.accent ?: colors.onSurface
        hovered || focused -> colors.onSurface
        else -> colors.onSurfaceVariant
    }
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(fill)
            .pointerHoverIcon(PointerIcon.Hand)
            .selectable(active, source, indication = null,
                enabled = LocalDetailNavigation.current?.enabled != false, role = Role.Tab, onClick = click)
            .heightIn(min = 36.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StitchIcon(icon, Modifier.size(18.dp), ink)
        Text(
            label, color = ink,
            style = if (active) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
internal fun CategoryStrip(current: MediaKind, select: (MediaKind) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    BoxWithConstraints(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(colors.surfaceContainerLow)) {
        // Keep the selected category visible at 320 dp, even after navigating from a search hit.
        val columns = if (maxWidth < 252.dp * layoutFontScale) 2 else 4
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp).selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (line in categories.chunked(columns)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    for (kind in line) {
                        val active = current == kind
                        val source = remember { MutableInteractionSource() }
                        val focused by source.collectIsFocusedAsState()
                        val pressed by source.collectIsPressedAsState()
                        val hovered by source.collectIsHoveredAsState()
                        val fill = when {
                            pressed -> colors.surfaceContainerHighest
                            focused -> colors.focusFill
                            active -> colors.surfaceContainerLowest
                            hovered -> colors.surfaceContainer
                            else -> colors.surfaceContainerLow
                        }
                        Box(
                            Modifier.weight(1f)
                                .testTag(kind.tabTag).selectable(active, source, indication = null, role = Role.Tab) { select(kind) }
                                .padding(vertical = 4.dp)
                                .then(if (active) Modifier.shadow(1.dp, shape) else Modifier.clip(shape))
                                .background(fill, shape)
                                .heightIn(min = 32.dp).padding(horizontal = 4.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (kind == MediaKind.SERIES) stringResource(Res.string.shell_tv) else kind.label(),
                                style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                                color = if (active) LocalThemeScene.current?.accent ?: colors.onSurface else colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModulesIcon(tint: Color) {
    Canvas(Modifier.size(22.dp)) {
        val cell = size.minDimension / 6f
        for (column in 0..2) for (row in 0..2) {
            drawRoundRect(
                color = tint, topLeft = Offset((column * 2 + .5f) * cell, (row * 2 + .5f) * cell),
                size = Size(cell, cell), cornerRadius = CornerRadius(cell * .16f),
            )
        }
    }
}

@Composable
internal fun BottomTabs(current: ShellPage, visit: (ShellPage) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val search = LocalLibrarySearch.current
    val enabled = LocalDetailNavigation.current?.enabled != false
    Row(Modifier.fillMaxWidth().background(LocalThemeScene.current?.controlFill ?: colors.surfaceContainerLowest).padding(horizontal = 12.dp).selectableGroup()) {
        for (page in ShellPage.entries) {
            // Search is an action over the current page, never a selected destination.
            if (page == ShellPage.Settings && search != null) {
                val label = stringResource(Res.string.library_search)
                val tag = if (LocalDesktopWindow.current == null) "librarySearch" else "bottomSearch"
                Column(Modifier.weight(1f).testTag(tag).semantics { contentDescription = label }
                    .clickable(enabled = enabled, role = Role.Button, onClick = search::show)
                    .heightIn(min = 64.dp).padding(top = 10.dp, bottom = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                    StitchIcon(Glyph.Search, Modifier.size(22.dp), colors.onSurfaceVariant)
                    Text(stringResource(Res.string.search_action), style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
            val active = current == page
            val ink = if (active) LocalThemeScene.current?.accent ?: colors.onSurface else colors.onSurfaceVariant
            val tag = page.tag
            Column(
                Modifier.weight(1f).testTag(tag).selectable(active, enabled = enabled,
                    role = Role.Tab) { visit(page) }
                    .heightIn(min = 64.dp).padding(top = 10.dp, bottom = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
            ) {
                if (page == ShellPage.Library) ModulesIcon(ink)
                else StitchIcon(page.icon, Modifier.size(22.dp), ink)
                Text(page.label(), style = MaterialTheme.typography.labelSmall, color = ink, textAlign = TextAlign.Center)
            }
        }
    }
}

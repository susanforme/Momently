package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import org.jetbrains.compose.resources.stringResource

internal class OpenEntry(val id: String, val consumed: () -> Unit)

@Composable
internal fun MediaKind.label() = stringResource(
    when (this) {
        MediaKind.MOVIE -> Res.string.category_movie
        MediaKind.GAME -> Res.string.category_game
        MediaKind.SERIES -> Res.string.category_series
        MediaKind.MUSIC -> Res.string.category_music
    },
)

@Composable
internal fun SectionTitle(title: String, dismiss: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ShellButton(Glyph.Back, stringResource(Res.string.shell_back), "shellBack", dismiss)
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun LibrarySearch(
    library: MediaLibrary,
    focus: FocusRequester,
    dismiss: () -> Unit,
    open: (MediaHit) -> Unit,
) {
    // Keep global queries in memory for the lifetime of this screen only.
    val query = remember { TextFieldState() }
    val input = query.text.toString()
    var kinds by remember { mutableStateOf(emptySet<MediaKind>()) }
    val compact = LocalShellCompact.current
    val gutter = if (compact) 16.dp else 24.dp
    val colors = MaterialTheme.colorScheme
    val label = stringResource(Res.string.library_search)
    Column(Modifier.fillMaxSize().imePadding()) {
        SectionTitle(if (compact) stringResource(Res.string.search_action) else label, dismiss, Modifier.padding(top = 6.dp))
        Column(Modifier.padding(horizontal = gutter)) {
            var focused by remember { mutableStateOf(false) }
            Row(
                Modifier.widthIn(max = 576.dp).fillMaxWidth().heightIn(min = 48.dp)
                    .background(colors.surfaceContainerLow, MaterialTheme.shapes.small)
                    .then(if (focused) Modifier.border(1.dp, colors.outline, MaterialTheme.shapes.small) else Modifier)
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StitchIcon(Glyph.Search, Modifier.size(18.dp), colors.onSurfaceVariant)
                BasicTextField(
                    query,
                    Modifier.weight(1f).focusRequester(focus).onFocusChanged { focused = it.isFocused }
                        .testTag("libraryQuery").semantics { contentDescription = label },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    decorator = { field ->
                        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                            if (input.isEmpty()) Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                            field()
                        }
                    },
                )
                if (input.isNotEmpty()) {
                    ShellButton(Glyph.Close, stringResource(Res.string.shell_clear), "clearQuery") {
                        query.clearText()
                        focus.requestFocus()
                    }
                }
            }
            LaunchedEffect(focus) { focus.requestFocus() }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                for (kind in listOf(MediaKind.MOVIE, MediaKind.SERIES, MediaKind.GAME, MediaKind.MUSIC)) {
                    val active = kind in kinds
                    Box(
                        Modifier.testTag("searchFilter-${kind.name}")
                            .toggleable(active, role = Role.Checkbox) { kinds = if (it) kinds + kind else kinds - kind }
                            .heightIn(min = 48.dp), contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            kind.label(),
                            Modifier.background(if (active) colors.primary else colors.surfaceContainerLow, CircleShape)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (active) colors.onPrimary else colors.onSurfaceVariant,
                        )
                    }
                }
                if (kinds.isNotEmpty()) TextButton({ kinds = emptySet() }) { Text(stringResource(Res.string.shell_reset)) }
            }
        }
        HorizontalDivider()
        val term = input.trim()
        if (term.isEmpty()) {
            Text(stringResource(Res.string.library_hint), Modifier.padding(gutter), color = colors.onSurfaceVariant)
        } else key(term) {
            val results = remember(library) {
                flow {
                    delay(150)
                    emitAll(library.search(term))
                }
            }
            RecordFeed(results) { hits ->
                val visible = remember(hits, kinds) { if (kinds.isEmpty()) hits else hits.filter { it.kind in kinds } }
                Column(Modifier.fillMaxSize().padding(horizontal = gutter)) {
                    Text(
                        stringResource(Res.string.shell_results, visible.size),
                        Modifier.padding(vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
                        color = colors.onSurfaceVariant,
                    )
                    if (visible.isEmpty()) Text(stringResource(Res.string.shelf_no_results))
                    else key(kinds) {
                        LazyColumn(
                            Modifier.fillMaxWidth().weight(1f, fill = false).clip(MaterialTheme.shapes.small)
                                .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small),
                        ) {
                            items(visible, key = { "${it.kind}-${it.id}" }) { hit ->
                                MediaResult(hit, "hit-${hit.id}", open)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MediaResult(hit: MediaHit, tag: String, open: (MediaHit) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().testTag(tag).clickable(role = Role.Button) { open(hit) }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val artworkHeight = if (hit.kind == MediaKind.MUSIC) 44.dp else 62.dp
        MediaArtwork(
            MediaRef(hit.kind, hit.id), hit.title,
            Modifier.size(44.dp, artworkHeight).clip(MaterialTheme.shapes.extraSmall),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(hit.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(hit.kind.label(), hit.subtitle).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        StitchIcon(Glyph.ChevronRight, Modifier.size(16.dp), muted)
    }
    HorizontalDivider()
}

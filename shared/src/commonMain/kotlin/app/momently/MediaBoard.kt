package app.momently

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

internal val BoardShape = RoundedCornerShape(4.dp)

@Composable
internal fun BoardHeader(
    title: String, backTag: String, close: () -> Unit, showSearch: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    val compact = LocalShellCompact.current
    Row(Modifier.fillMaxWidth().padding(start = if (compact) 2.dp else 18.dp, end = if (compact) 16.dp else 24.dp)
        .heightIn(min = if (compact) 55.dp else 64.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 8.dp)) {
        val back = stringResource(Res.string.shell_back)
        StitchIconButton(close, Modifier.size(if (compact) 48.dp else 32.dp).focusRequester(focus).testTag(backTag).semantics { contentDescription = back }) {
            StitchIcon(Glyph.Back, Modifier.size(20.dp))
        }
        Text(title, Modifier.weight(1f).padding(end = if (compact) 8.dp else 0.dp).semantics { heading() }, style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (showSearch) CompactDetailSearch()
        actions()
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    HorizontalDivider()
}

@Composable
internal fun BoardCard(
    modifier: Modifier = Modifier, muted: Boolean = false, shape: androidx.compose.ui.graphics.Shape = BoardShape,
    emphasized: Boolean = false, content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = shape, border = BorderStroke(1.dp, if (emphasized) colors.primary else colors.outlineVariant),
        color = if (muted) colors.surfaceContainerLow else colors.surfaceContainerLowest) {
        Column(Modifier.padding(if (LocalShellCompact.current) 12.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
internal fun BoardLabel(text: String, mono: Boolean = false, selected: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = BoardShape, color = if (selected) colors.primary else colors.surfaceContainer,
        contentColor = if (selected) colors.onPrimary else colors.onSurfaceVariant) {
        Text(text, Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            fontFamily = if (mono) FontFamily.Monospace else null, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun BoardHeading(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

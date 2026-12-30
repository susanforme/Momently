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
    Row(Modifier.fillMaxWidth().padding(horizontal = if (LocalShellCompact.current) 8.dp else 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val back = stringResource(Res.string.shell_back)
        StitchIconButton(close, Modifier.focusRequester(focus).testTag(backTag).semantics { contentDescription = back }) {
            StitchIcon(Glyph.Back, Modifier.size(20.dp))
        }
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (showSearch) CompactDetailSearch()
        actions()
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    HorizontalDivider()
}

@Composable
internal fun BoardCard(modifier: Modifier = Modifier, muted: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = BoardShape, border = BorderStroke(1.dp, colors.outlineVariant),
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

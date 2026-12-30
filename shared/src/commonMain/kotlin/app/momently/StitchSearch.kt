package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Standard local query control. The window bar and inline shelf search have their own densities. */
@Composable
internal fun StitchSearch(
    field: TextFieldState, hint: String, modifier: Modifier = Modifier, enabled: Boolean = true,
    transform: InputTransformation? = null,
) {
    val colors = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val ink = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = .38f)
    val muted = if (enabled) colors.onSurfaceVariant else ink
    val shape = MaterialTheme.shapes.small
    val type = MaterialTheme.typography.bodyMedium
    val touchInset = if (LocalShellCompact.current) 4.dp else 0.dp
    BasicTextField(
        state = field, inputTransformation = transform, interactionSource = source, enabled = enabled,
        modifier = modifier.semantics { contentDescription = hint },
        lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(colors.primary), textStyle = type.copy(color = ink),
        decorator = { edit ->
            Row(Modifier.fillMaxWidth().padding(vertical = touchInset)
                .clip(shape).background(if (focused) colors.focusFill else colors.surfaceContainerLowest)
                .border(1.dp, colors.outlineVariant, shape)
                .heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StitchIcon(Glyph.Search, Modifier.size(18.dp), muted)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (field.text.isEmpty()) Text(hint, style = type, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    edit()
                }
            }
        },
    )
}

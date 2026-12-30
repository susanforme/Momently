package app.momently

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp

private enum class ButtonStyle { Primary, Outline, Text }

private val ActionPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

@Composable
internal fun StitchButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    shape: Shape = MaterialTheme.shapes.small, colors: ButtonColors? = null,
    elevation: ButtonElevation? = null, contentPadding: PaddingValues = ActionPadding,
    content: @Composable RowScope.() -> Unit,
) = ActionButton(ButtonStyle.Primary, onClick, modifier, enabled, shape, colors, contentPadding,
    elevation = elevation, content = content)

@Composable
fun StitchOutlinedButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    shape: Shape = MaterialTheme.shapes.small, colors: ButtonColors? = null,
    border: BorderStroke? = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    contentPadding: PaddingValues = ActionPadding, interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) = ActionButton(ButtonStyle.Outline, onClick, modifier, enabled, shape, colors, contentPadding,
    border = border, interactionSource = interactionSource, content = content)

@Composable
internal fun StitchTextButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    content: @Composable RowScope.() -> Unit,
) = ActionButton(ButtonStyle.Text, onClick, modifier, enabled, MaterialTheme.shapes.small, null,
    contentPadding, content = content)

/** Keep Material's tap, keyboard activation and accessibility semantics across all three variants. */
@Composable
private fun ActionButton(
    style: ButtonStyle, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, shape: Shape,
    colors: ButtonColors?, contentPadding: PaddingValues, border: BorderStroke? = null,
    elevation: ButtonElevation? = null, interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    val palette = MaterialTheme.colorScheme
    val hot = enabled && (hovered || pressed)
    val filled = style == ButtonStyle.Primary
    val fill = when {
        filled -> if (hot) palette.primaryContainer else palette.primary
        pressed -> palette.surfaceVariant
        hot -> palette.surfaceContainerLow
        style == ButtonStyle.Text -> Color.Transparent
        else -> palette.surfaceContainerLowest
    }
    val ink = when {
        filled -> if (hot) palette.onPrimaryContainer else palette.onPrimary
        style == ButtonStyle.Text && !hot -> palette.onSurfaceVariant
        else -> palette.onSurface
    }
    val actionColors = colors ?: ButtonDefaults.buttonColors(
        containerColor = fill, contentColor = ink,
        disabledContainerColor = fill, disabledContentColor = ink,
    )
    val focusRing = if (!enabled || !focused) Modifier else Modifier.drawBehind {
        // Leave a 2 dp gap between the button and the keyboard focus indicator.
        val outset = 3.dp.toPx()
        val outline = shape.createOutline(Size(size.width + 2 * outset, size.height + 2 * outset), layoutDirection, this)
        translate(-outset, -outset) { drawOutline(outline, palette.primary, style = Stroke(2.dp.toPx())) }
    }
    Button(
        onClick, modifier.then(focusRing).then(if (!enabled && colors == null) Modifier.alpha(.4f) else Modifier)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default),
        enabled = enabled, shape = shape, colors = actionColors, elevation = elevation, border = border,
        contentPadding = contentPadding, interactionSource = source, content = content,
    )
}

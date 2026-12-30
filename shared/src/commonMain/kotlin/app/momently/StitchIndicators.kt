package app.momently

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.momently.resources.Res
import app.momently.resources.working_static
import org.jetbrains.compose.resources.stringResource

// A null callback means the parent row already owns input, focus and semantics.
// Do not expose a second checkbox or announce the same state twice.
@Composable
private fun IndicatorTarget(
    modifier: Modifier, checked: Boolean, enabled: Boolean, role: Role, change: ((Boolean) -> Unit)?,
    content: @Composable () -> Unit,
) {
    val alpha = if (enabled) 1f else .4f
    if (change == null) {
        Box(modifier.alpha(alpha), contentAlignment = Alignment.Center) { content() }
        return
    }
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val focus by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val input = if (role == Role.RadioButton) {
        Modifier.selectable(checked, interaction, indication = null, enabled = enabled, role = role) { change(true) }
    } else Modifier.toggleable(checked, interaction, indication = null, enabled = enabled, role = role, onValueChange = change)
    Box(modifier.pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .then(input).alpha(alpha).sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .then(when {
            enabled && focus -> Modifier.background(colors.focusFill, shape)
            enabled && (pressed || hover) -> Modifier.background(colors.surfaceContainerLow, shape)
            else -> Modifier
        }),
        contentAlignment = Alignment.Center) { content() }
}

@Composable
internal fun StitchCheckbox(
    checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.extraSmall
    IndicatorTarget(modifier, checked, enabled, Role.Checkbox, onCheckedChange) {
        Box(Modifier.size(16.dp).background(if (checked) colors.primary else colors.surfaceContainerLowest, shape)
            .border(1.dp, if (checked) colors.primary else colors.outline, shape), contentAlignment = Alignment.Center) {
            if (checked) StitchIcon(Glyph.Check, Modifier.size(16.dp), colors.onPrimary)
        }
    }
}

@Composable
internal fun StitchRadioButton(
    selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    IndicatorTarget(modifier, selected, enabled, Role.RadioButton, if (onClick == null) null else ({ onClick() })) {
        Box(Modifier.size(16.dp).background(colors.surfaceContainerLowest, CircleShape)
            .border(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outline, CircleShape),
            contentAlignment = Alignment.Center) {
            if (selected) Spacer(Modifier.size(8.dp).background(colors.primary, CircleShape))
        }
    }
}

@Composable
internal fun StitchSwitch(
    checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val target = if (checked) 20.dp else 0.dp
    val offset = if (LocalReducedMotion.current) target else animateDpAsState(
        target, animationSpec = tween(150), label = "switch thumb",
    ).value
    val thumb = when {
        checked -> colors.onPrimary
        colors.surfaceContainerLowest.luminance() < .5f -> colors.onSurfaceVariant
        else -> colors.surfaceContainerLowest
    }
    IndicatorTarget(modifier, checked, enabled, Role.Switch, onCheckedChange) {
        Box(Modifier.size(44.dp, 24.dp).background(if (checked) colors.primary else colors.surfaceVariant, CircleShape)
            .padding(4.dp), contentAlignment = Alignment.CenterStart) {
            Spacer(Modifier.offset(x = offset).size(16.dp).shadow(1.dp, CircleShape).background(thumb, CircleShape))
        }
    }
}

/** A missing value is indeterminate. A known zero must remain distinguishable to assistive technology. */
@Composable
internal fun StitchProgress(modifier: Modifier = Modifier, progress: (() -> Float)? = null) {
    val fraction = progress?.invoke()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    if (fraction == null && LocalReducedMotion.current) {
        Text(stringResource(Res.string.working_static),
            modifier.progressSemantics().semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.labelMedium)
        return
    }
    val phase = if (fraction == null) loadingPhase() else null
    val colors = MaterialTheme.colorScheme
    val semantics = if (fraction == null) Modifier.progressSemantics() else Modifier.progressSemantics(fraction)
    Canvas(modifier.then(semantics).width(240.dp).height(6.dp).clip(CircleShape)) {
        drawRect(colors.surfaceContainerLow)
        val length = size.width * (fraction ?: .32f)
        val start = if (phase == null) 0f else phase.value * (size.width + length) - length
        val left = if (layoutDirection == LayoutDirection.Rtl) size.width - start - length else start
        if (length > 0f) drawRoundRect(colors.primary, Offset(left, 0f), Size(length, size.height),
            CornerRadius(size.height / 2f))
    }
}

@Composable
internal fun StitchSpinner(
    modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, strokeWidth: Dp = 2.dp,
) {
    if (LocalReducedMotion.current) {
        val label = stringResource(Res.string.working_static)
        Text("…", modifier.progressSemantics().semantics { contentDescription = label }, color = color)
        return
    }
    val phase = loadingPhase()
    Canvas(modifier.progressSemantics().size(24.dp)) {
        val stroke = strokeWidth.toPx()
        val diameter = size.minDimension - stroke
        if (diameter <= 0f) return@Canvas
        drawCircle(color.copy(alpha = color.alpha * .18f), diameter / 2f, style = Stroke(stroke))
        drawArc(color, phase.value * 360f - 90f, 100f, useCenter = false,
            topLeft = Offset(center.x - diameter / 2f, center.y - diameter / 2f),
            size = Size(diameter, diameter), style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

@Composable
private fun loadingPhase(): State<Float> {
    val transition = rememberInfiniteTransition(label = "loading")
    return transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "phase")
}

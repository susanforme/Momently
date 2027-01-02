package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

internal data class SelectOption(
    val label: String,
    val tag: String,
    val checked: Boolean,
    val dividerBefore: Boolean = false,
    val hint: String? = null,
)

internal class SelectPosition(private val gap: Int, private val alignEnd: Boolean = false) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        val left = anchorBounds.left
        val right = anchorBounds.right - popupContentSize.width
        val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val alignRight = if (layoutDirection == LayoutDirection.Ltr) alignEnd else !alignEnd
        val x = if (alignRight) {
            if (right >= 0) right else left
        } else if (left <= maxX) left else right
        val below = windowSize.height - anchorBounds.bottom
        val y = if (below >= gap + popupContentSize.height || below >= anchorBounds.top) {
            anchorBounds.bottom + gap
        } else anchorBounds.top - gap - popupContentSize.height
        return IntOffset(x.coerceIn(0, maxX),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
    }
}

@Composable
internal fun StitchSelect(
    value: String,
    tag: String,
    options: List<SelectOption>,
    modifier: Modifier = Modifier,
    field: Boolean = false,
    icon: Glyph? = null,
    iconOnly: Boolean = false,
    description: String = value,
    compact: Boolean = LocalShellCompact.current,
    enabled: Boolean = true,
    shelfPill: Boolean = false,
    settingsField: Boolean = false,
    onSelect: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val focus by interaction.collectIsFocusedAsState()
    val trigger = remember { FocusRequester() }
    val available = enabled && options.isNotEmpty()
    var expanded by remember(available) { mutableStateOf(false) }
    var width by remember { mutableIntStateOf(0) }
    val active = expanded || focus
    val shape = when {
        shelfPill -> androidx.compose.foundation.shape.CircleShape
        settingsField -> MaterialTheme.shapes.small
        else -> MaterialTheme.shapes.large
    }
    val pillColor = if (shelfPill) LocalThemeScene.current?.controlFill else null
    val ink = if (available) colors.onSurface else colors.onSurface.copy(alpha = .38f)
    val accent = if (available) colors.onSurfaceVariant else ink
    val fullWidth = field || settingsField
    val height = when {
        compact -> 48.dp
        field -> 40.dp
        shelfPill || settingsField -> 36.dp
        else -> 32.dp
    }
    Box(modifier) {
        Row(
            Modifier.then(when {
                fullWidth -> Modifier.fillMaxWidth()
                iconOnly -> Modifier.width(height)
                else -> Modifier
            }).heightIn(min = height).onSizeChanged { width = it.width }
                .testTag(tag).semantics {
                    contentDescription = description
                    if (expanded) collapse { expanded = false; true }
                    else if (available) expand { expanded = true; true }
                }
                .focusRequester(trigger)
                .onPreviewKeyEvent {
                    if (available && it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown) {
                        expanded = true
                        true
                    } else false
                }
                .pointerHoverIcon(if (available) PointerIcon.Hand else PointerIcon.Default)
                .clickable(interaction, indication = null, enabled = available, role = Role.Button) { expanded = true }
                // Keep a full touch target around the smaller visual pill.
                .padding(vertical = if (!compact || !shelfPill) 0.dp else if (pillColor != null) 9.dp else 8.dp)
                .clip(shape)
                .background(when {
                    active && available -> colors.focusFill
                    pressed || (!field && hover) -> colors.surfaceContainerLow
                    else -> pillColor ?: colors.surfaceContainerLowest
                })
                .border(1.dp, colors.outlineVariant, shape)
                .padding(horizontal = if (iconOnly) 0.dp else 12.dp, vertical = 6.dp),
            horizontalArrangement = if (iconOnly) Arrangement.Center else Arrangement.spacedBy(if (shelfPill) 4.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) StitchIcon(icon, Modifier.size(16.dp), if (active) ink else accent)
            if (!iconOnly) {
                Text(value, if (fullWidth) Modifier.weight(1f) else Modifier.widthIn(max = 146.dp),
                    color = if (shelfPill && !active) accent else ink,
                    maxLines = if (fullWidth) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                    style = if (field) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.labelMedium)
                if (!shelfPill) StitchIcon(if (field) Glyph.Unfold else Glyph.ChevronDown, Modifier.size(if (fullWidth) 18.dp else 16.dp), accent)
            }
        }
        if (expanded) {
            fun dismiss() {
                expanded = false
                trigger.requestFocus()
            }
            val position = remember(density, settingsField) {
                SelectPosition(with(density) { (if (settingsField) 6.dp else 8.dp).roundToPx() }, alignEnd = settingsField)
            }
            val menuWidth = when {
                settingsField -> 208.dp
                field -> with(density) { width.toDp() }
                else -> 192.dp
            }
            Popup(position, ::dismiss, PopupProperties(focusable = true)) {
                SelectList(options, tag, field, compact, menuWidth,
                    ::dismiss) { index ->
                    dismiss()
                    onSelect(index)
                }
            }
        }
    }
}

@Composable
private fun SelectList(
    options: List<SelectOption>, tag: String, field: Boolean, compact: Boolean, width: Dp,
    dismiss: () -> Unit, choose: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val requesters = remember(options.size) { List(options.size) { FocusRequester() } }
    val first = options.indexOfFirst { it.checked }.coerceAtLeast(0)
    LaunchedEffect(requesters) { requesters[first].requestFocus() }
    Surface(
        Modifier.width(width).heightIn(max = 480.dp).testTag(tag + "Menu"),
        shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerLowest,
        border = BorderStroke(1.dp, colors.outlineVariant), shadowElevation = 8.dp,
    ) {
        Column(Modifier.stitchVerticalScroll(rememberScrollState()).padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            options.forEachIndexed { index, option ->
                if (option.dividerBefore) HorizontalDivider(Modifier.padding(vertical = 4.dp), color = colors.outlineVariant)
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val focused by interaction.collectIsFocusedAsState()
                val pressed by interaction.collectIsPressedAsState()
                val highlight = option.checked || hovered || focused || pressed
                val ink = if (highlight) colors.onSurface else colors.onSurfaceVariant
                Row(
                    Modifier.fillMaxWidth().heightIn(min = if (compact) 48.dp else if (field) 36.dp else 32.dp)
                        .testTag(option.tag).semantics { selected = option.checked }
                        .focusRequester(requesters[index])
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.DirectionDown -> requesters[(index + 1) % options.size].requestFocus()
                                Key.DirectionUp -> requesters[(index + options.lastIndex) % options.size].requestFocus()
                                Key.Escape -> dismiss()
                                else -> return@onPreviewKeyEvent false
                            }
                            true
                        }
                        .clip(MaterialTheme.shapes.large)
                        .background(if (highlight) colors.surfaceContainerLow else colors.surfaceContainerLowest)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(interaction, indication = null) { choose(index) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(option.label, Modifier.weight(1f), color = ink,
                        style = if (option.checked) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium)
                    option.hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
                    if (option.checked) StitchIcon(Glyph.Check, Modifier.size(16.dp), ink)
                }
            }
        }
    }
}

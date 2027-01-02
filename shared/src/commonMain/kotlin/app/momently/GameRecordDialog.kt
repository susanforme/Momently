package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

internal val LocalGameRecordEnabled = compositionLocalOf { true }

@Composable
internal fun GameRecordDialog(
    title: String, glyph: Glyph, action: String, dirty: Boolean, valid: Boolean,
    dismiss: () -> Unit, save: suspend () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var discard by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    fun close() {
        if (saving) return
        if (discard) discard = false else if (dirty) discard = true else dismiss()
    }
    fun submit() {
        if (!valid || saving) return
        saving = true
        failed = false
        scope.launch {
            try {
                save()
                dismiss()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                saving = false
            }
        }
    }
    val requestClose by rememberUpdatedState(::close)
    Dialog(::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()
            .padding(if (compact) 0.dp else 24.dp),
            contentAlignment = if (compact) Alignment.BottomCenter else Alignment.Center) {
            Spacer(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { requestClose() } })
            val available = if (compact) maxHeight * .9f else maxHeight
            val pin = available >= 260.dp * layoutFontScale
            val shape = if (compact) RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp) else MaterialTheme.shapes.extraLarge
            val bounds = if (compact) Modifier.fillMaxWidth() else Modifier.widthIn(max = 512.dp).fillMaxWidth()
            Surface(bounds.heightIn(max = available).testTag(if (compact) "gameRecordSheet" else "gameRecordDialog")
                .semantics { paneTitle = title }, shape = shape, color = colors.surfaceContainerLowest,
                border = BorderStroke(1.dp, colors.outlineVariant), shadowElevation = 12.dp) {
                if (discard) {
                    DraftDecision(stringResource(Res.string.confirm_discard), stringResource(Res.string.discard),
                        edit = { discard = false }, confirm = dismiss)
                    return@Surface
                }
                // On short windows the whole form scrolls so the keyboard cannot strand the footer.
                Column(Modifier.stitchVerticalScroll(if (pin) rememberScrollState() else scroll)
                    .then(if (pin) Modifier.heightIn(max = available) else Modifier)) {
                    Column(if (!compact) Modifier else Modifier.pointerInput(Unit) {
                        var distance = 0f
                        detectVerticalDragGestures(onDragStart = { distance = 0f },
                            onDragEnd = { if (distance > 48.dp.toPx()) requestClose() }) { _, amount -> distance += amount }
                    }) {
                        if (compact) Spacer(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp, bottom = 4.dp)
                            .size(36.dp, 4.dp).background(colors.outlineVariant, CircleShape))
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = if (compact) 0.dp else 8.dp, bottom = if (compact) 0.dp else 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!compact) StitchIcon(glyph)
                            Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                            val closeLabel = stringResource(Res.string.metadata_close)
                            StitchIconButton(::close, Modifier.testTag("gameRecordClose").semantics { contentDescription = closeLabel },
                                enabled = !saving) { StitchIcon(Glyph.Close) }
                        }
                    }
                    HorizontalDivider()
                    Column((if (pin) Modifier.weight(1f, fill = false).stitchVerticalScroll(scroll) else Modifier)
                        .fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp)) {
                        CompositionLocalProvider(LocalGameRecordEnabled provides !saving) {
                            content()
                        }
                    }
                    HorizontalDivider()
                    if (failed) Text(stringResource(Res.string.save_error),
                        Modifier.padding(8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
                    if (saving) BusyBar(Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth().background(colors.surfaceContainerLow).padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        val button = when {
                            compact -> Modifier.weight(1f).heightIn(min = 40.dp)
                            layoutFontScale <= 1f -> Modifier.height(36.dp)
                            else -> Modifier.heightIn(min = 36.dp)
                        }
                        StitchOutlinedButton(::close, button.testTag("cancelEntry"), enabled = !saving, shape = PanelShape,
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = colors.surfaceContainerLowest),
                            border = BorderStroke(1.dp, colors.outlineVariant), contentPadding = PaddingValues(12.dp, 8.dp)) {
                            Text(stringResource(Res.string.cancel_label), style = MaterialTheme.typography.labelMedium)
                        }
                        StitchButton(::submit, button.testTag("saveEntry"), enabled = valid && !saving,
                            shape = PanelShape, contentPadding = PaddingValues(if (compact) 8.dp else 16.dp, 8.dp)) {
                            Text(action, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun GameField(
    label: String, tag: String, state: TextFieldState, modifier: Modifier = Modifier,
    unit: String? = null, hint: String = "", numeric: Boolean = false, decimal: Boolean = false,
    invalid: Boolean = false, multiline: Boolean = false, mono: Boolean = false, suffix: Glyph? = null,
) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    var focused by remember { mutableStateOf(false) }
    val outline = if (invalid) colors.error else colors.outlineVariant
    val style = if (numeric || decimal || mono) MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
        else MaterialTheme.typography.bodySmall
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (label.isNotBlank()) Text(label, style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium)
        BasicTextField(state, Modifier.fillMaxWidth().testTag(tag)
            .semantics { contentDescription = label.ifBlank { unit.orEmpty() } }
            .onFocusChanged { focused = it.isFocused }
            .then(if (focused) Modifier.background(colors.focusFill, PanelShape) else Modifier)
            .border(1.dp, outline, PanelShape),
            enabled = LocalGameRecordEnabled.current,
            textStyle = style.copy(color = colors.onSurface), cursorBrush = SolidColor(colors.primary),
            lineLimits = if (multiline) TextFieldLineLimits.MultiLine(2, 5) else TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(
                keyboardType = when {
                    numeric -> KeyboardType.Number
                    decimal -> KeyboardType.Decimal
                    else -> KeyboardType.Text
                },
                imeAction = if (multiline) ImeAction.Default else ImeAction.Next,
            ), decorator = { input ->
                Row(Modifier.heightIn(min = if (multiline) 64.dp else 40.dp)
                    .padding(horizontal = if (compact) 10.dp else 12.dp, vertical = if (multiline) 10.dp else 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.weight(1f)) {
                        if (state.text.isEmpty() && hint.isNotEmpty()) Text(hint, style = style, color = colors.onSurfaceVariant)
                        input()
                    }
                    if (unit != null) Text(unit, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    if (suffix != null) StitchIcon(suffix, Modifier.size(16.dp), colors.onSurfaceVariant)
                }
            })
    }
}

@Composable
internal fun GameFieldPair(left: @Composable () -> Unit, right: @Composable () -> Unit) {
    val gap = if (LocalShellCompact.current) 8.dp else 12.dp
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 280.dp * layoutFontScale) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            left()
            right()
        } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            Box(Modifier.weight(1f)) { left() }
            Box(Modifier.weight(1f)) { right() }
        }
    }
}

internal data class PlatformTile(val tag: String, val label: String, val logo: String, val checked: Boolean)

@Composable
internal fun PlatformTiles(
    label: String, items: List<PlatformTile>, collapseOnPhone: Boolean = false,
    secondary: (@Composable () -> Unit)? = null, select: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val foldable = compact && collapseOnPhone && items.size > 3 && items.take(3).any { it.checked }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val choices = if (foldable && !expanded) items.take(3) else items
    Column(Modifier.selectableGroup().fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (foldable) {
                val state = stringResource(if (expanded) Res.string.record_expanded else Res.string.record_collapsed)
                Row(Modifier.weight(1f).testTag("gamePlatformExpand")
                    .semantics { stateDescription = state }
                    .clickable(enabled = LocalGameRecordEnabled.current, role = Role.Button) { expanded = !expanded }
                    .heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    StitchIcon(if (expanded) Glyph.Unfold else Glyph.ChevronDown, Modifier.size(18.dp))
                }
            } else Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            secondary?.invoke()
        }
        val measurer = rememberTextMeasurer()
        val labelStyle = MaterialTheme.typography.labelSmall
        val longest = choices.maxOfOrNull { measurer.measure(it.label, style = labelStyle, maxLines = 1).size.width } ?: 0
        val padding = if (compact) 6.dp else 12.dp
        val logoSize = if (compact) 16.dp else 20.dp
        val cell = with(LocalDensity.current) { longest.toDp() } + logoSize + 6.dp + padding * 2 + 2.dp
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = ((maxWidth + 8.dp) / (cell + 8.dp)).toInt().coerceIn(1, 3)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                choices.chunked(columns).forEachIndexed { row, group ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        group.forEachIndexed { index, item ->
                            Row(Modifier.weight(1f).testTag(item.tag).clip(PanelShape)
                                .background(if (item.checked) colors.surfaceContainerLow else colors.surfaceContainerLowest)
                                .border(if (item.checked) 2.dp else 1.dp,
                                    if (item.checked) colors.primary else colors.outlineVariant, PanelShape)
                                .selectable(item.checked, enabled = LocalGameRecordEnabled.current, role = Role.RadioButton) { select(row * columns + index) }
                                .heightIn(min = if (compact) 44.dp else 40.dp)
                                .padding(horizontal = padding, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp, if (compact) Alignment.CenterHorizontally else Alignment.Start)) {
                                if (item.logo.isEmpty()) StitchIcon(Glyph.System, Modifier.size(18.dp))
                                else ArchivePlatformLogo(item.logo, Modifier.size(logoSize))
                                Text(item.label, style = labelStyle)
                            }
                        }
                        if (choices.size > columns) repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

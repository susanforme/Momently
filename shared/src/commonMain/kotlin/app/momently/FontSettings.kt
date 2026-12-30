package app.momently

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

private val AppFont.label
    get() = when (this) {
        AppFont.Stitch -> Res.string.font_stitch
        AppFont.System -> Res.string.font_system
        AppFont.Serif -> Res.string.font_serif
        AppFont.Monospace -> Res.string.font_monospace
        AppFont.Imported -> Res.string.font_imported
    }

private enum class FontPrompt { Replace, Remove }

@Composable
internal fun FontSettings() {
    val fonts = LocalFonts.current ?: return
    var open by remember { mutableStateOf(false) }
    val title = stringResource(Res.string.font_title)
    val visible = if (fonts.family == AppFont.Imported && fonts.custom == null) AppFont.Stitch else fonts.family
    val current = stringResource(visible.label) + " · " + fonts.percent + "%"
    val colors = MaterialTheme.colorScheme
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
    Row(
        Modifier.fillMaxWidth().testTag("appearanceFonts").clickable(role = Role.Button) { open = true }
            .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(Gap), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            // Keep the route back to defaults readable even with an unsuitable imported font.
            Text(title, style = MaterialTheme.typography.labelLarge, fontFamily = FontFamily.Default)
            Text(current, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (fonts.problem != null) {
            val warning = stringResource(Res.string.font_warning)
            StitchIcon(Glyph.Info, Modifier.semantics { contentDescription = warning }, colors.error)
        }
        StitchIcon(Glyph.ChevronRight, tint = colors.onSurfaceVariant)
    }
    if (open) FontDialog(fonts, current) { open = false }
}

@Composable
private fun FontDialog(fonts: FontSettingsState, current: String, close: () -> Unit) {
    var prompt by remember { mutableStateOf<FontPrompt?>(null) }
    val scroll = rememberScrollState()
    LaunchedEffect(fonts) { fonts.loadIfNeeded() }
    val idle = !fonts.busy
    val colors = MaterialTheme.colorScheme
    val muted = colors.onSurfaceVariant
    val title = stringResource(Res.string.font_title)
    val done = stringResource(Res.string.font_done)
    val issue = fonts.problem
    fun back() {
        if (idle) {
            if (prompt == null) close() else prompt = null
        }
    }
    Dialog(onDismissRequest = ::back) {
        StitchDialogSurface(Modifier.widthIn(max = 520.dp).fillMaxWidth().testTag("fontDialog")
            .semantics { paneTitle = title }, shape = PanelShape) {
            val action = prompt
            if (action != null) {
                FontConfirmation(action, cancel = { prompt = null }) {
                    prompt = null
                    if (action == FontPrompt.Remove) fonts.removeFile() else fonts.importFile()
                }
            } else Column {
                Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 8.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Default)
                    StitchIconButton(::back, Modifier.testTag("fontClose").semantics { contentDescription = done },
                        enabled = idle) { StitchIcon(Glyph.Close) }
                }
                if (!idle) BusyBar(Modifier.fillMaxWidth().testTag("fontBusy"))
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(scroll)
                        .padding(start = Gutter, end = Gutter, top = Gap, bottom = Gutter),
                    verticalArrangement = Arrangement.spacedBy(Gap),
                ) {
                    if (issue != null) {
                        LaunchedEffect(issue) { scroll.scrollTo(0) }
                        Text(stringResource(when (issue) {
                            FontProblem.Load -> Res.string.font_error_load
                            FontProblem.Import -> Res.string.font_error_import
                            FontProblem.Remove -> Res.string.font_error_remove
                            FontProblem.Preference -> Res.string.font_error_preference
                        }), Modifier.testTag("fontError").semantics { liveRegion = LiveRegionMode.Polite },
                            color = colors.error, fontFamily = FontFamily.Default)
                        if (issue == FontProblem.Load || issue == FontProblem.Preference) {
                            StitchOutlinedButton({ fonts.retry() }, Modifier.testTag("fontRetry"), enabled = idle) {
                                Text(stringResource(Res.string.font_retry), fontFamily = FontFamily.Default)
                            }
                        }
                    }
                    Surface(Modifier.fillMaxWidth(), color = colors.surfaceContainerLow, shape = PanelShape) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(current, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.labelMedium, color = muted)
                            Text(stringResource(Res.string.font_sample), Modifier.testTag("fontPreview"),
                                style = MaterialTheme.typography.headlineMedium)
                            Text(stringResource(Res.string.font_sample_body), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(stringResource(Res.string.font_size), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleSmall)
                    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (percent in fontSizes) {
                            val selected = percent == fonts.percent
                            Surface(selected = selected, onClick = { fonts.resize(percent) }, modifier = Modifier.testTag("fontSize-$percent"),
                                enabled = idle, shape = MaterialTheme.shapes.small,
                                color = if (selected) colors.primary else colors.surfaceContainerLow) {
                                Box(Modifier.sizeIn(minWidth = 56.dp, minHeight = 48.dp)
                                    .padding(horizontal = 8.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                                    Text("$percent%", style = MaterialTheme.typography.labelLarge, fontFamily = FontFamily.Default)
                                }
                            }
                        }
                    }
                    Text(stringResource(Res.string.font_family), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleSmall)
                    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Gap)) {
                        for (family in AppFont.entries) {
                            if (family == AppFont.Imported && fonts.custom == null) continue
                            val selected = if (fonts.custom == null && fonts.family == AppFont.Imported)
                                family == AppFont.Stitch else fonts.family == family
                            Row(Modifier.testTag("fontFamily-" + family.name)
                                .selectable(selected, enabled = idle, role = Role.RadioButton, onClick = { fonts.select(family) })
                                .heightIn(min = 48.dp).padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StitchRadioButton(selected, onClick = null, enabled = idle)
                                Text(stringResource(family.label), style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Default)
                            }
                        }
                    }
                    StitchTextButton({ fonts.reset() }, Modifier.testTag("fontReset").heightIn(min = 48.dp), enabled = idle) {
                        Text(stringResource(Res.string.font_reset), fontFamily = FontFamily.Default)
                    }
                    HorizontalDivider()
                    Text(stringResource(Res.string.font_file), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(Res.string.font_file_hint), style = MaterialTheme.typography.bodySmall,
                        color = muted, fontFamily = FontFamily.Default)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                        StitchOutlinedButton({
                            if (fonts.hasFile) prompt = FontPrompt.Replace else fonts.importFile()
                        }, Modifier.testTag("fontImport").heightIn(min = 48.dp), enabled = idle) {
                            Text(stringResource(if (fonts.hasFile) Res.string.font_replace else Res.string.font_import),
                                fontFamily = FontFamily.Default)
                        }
                        if (fonts.hasFile) StitchTextButton({ prompt = FontPrompt.Remove },
                            Modifier.testTag("fontRemove").heightIn(min = 48.dp), enabled = idle) {
                            Text(stringResource(Res.string.font_remove), color = colors.error, fontFamily = FontFamily.Default)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FontConfirmation(action: FontPrompt, cancel: () -> Unit, confirm: () -> Unit) {
    val remove = action == FontPrompt.Remove
    val focus = remember { FocusRequester() }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
        Text(stringResource(if (remove) Res.string.font_remove_question else Res.string.font_replace_question),
            Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Default)
        Text(stringResource(if (remove) Res.string.font_remove_hint else Res.string.font_replace_hint),
            style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Default)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Gap, Alignment.End)) {
            StitchTextButton(cancel, Modifier.focusRequester(focus).testTag("fontCancel").heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.cancel_label), fontFamily = FontFamily.Default)
            }
            StitchButton(confirm, Modifier.testTag("fontConfirm").heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (remove) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary)) {
                Text(stringResource(if (remove) Res.string.font_remove else Res.string.font_choose),
                    fontFamily = FontFamily.Default)
            }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

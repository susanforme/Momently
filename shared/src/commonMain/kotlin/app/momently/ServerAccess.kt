package app.momently

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.momently.media.ServerKind
import app.momently.media.ServerProfile
import app.momently.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ServerAccessSheet(
    newAccount: Boolean, enabled: Boolean, notice: StringResource?, dismiss: () -> Unit, body: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().imePadding().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
                dismiss()
                true
            } else false
        }, contentAlignment = Alignment.BottomCenter) {
            Spacer(Modifier.matchParentSize().clickable(enabled = enabled, onClick = dismiss).clearAndSetSemantics {})
            Surface(Modifier.widthIn(max = 448.dp).fillMaxWidth().testTag("serverAccessSheet"),
                color = colors.surfaceContainerLowest,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
                Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(if (newAccount) Res.string.stitch_settings_server_add else Res.string.server_signin),
                            Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                        val label = stringResource(Res.string.cancel_label)
                        StitchIconButton(dismiss, Modifier.testTag("serverSheetClose").semantics { contentDescription = label },
                            enabled = enabled) { StitchIcon(Glyph.Close) }
                    }
                    if (notice != null) Text(stringResource(notice),
                        Modifier.testTag("serverNotice").semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (enabled) colors.error else colors.onSurfaceVariant)
                    if (!enabled) BusyBar(Modifier.fillMaxWidth())
                    body()
                }
            }
        }
    }
}

@Composable
internal fun ServerAccess(
    profile: ServerProfile?, enabled: Boolean, dismiss: () -> Unit,
    connect: (ServerKind, String, String, String, String) -> Unit,
) {
    var kind by remember { mutableStateOf(ServerKind.EMBY) }
    val name = remember { TextFieldState() }
    val address = remember { TextFieldState() }
    val username = remember { TextFieldState() }
    val password = remember { TextFieldState() }
    DisposableEffect(password) { onDispose { password.clearText() } }
    val cleartext = (profile?.baseUrl ?: address.text.toString()).trimStart().startsWith("http://")
    val valid = profile != null || (name.text.isNotBlank() && address.text.isNotBlank() && username.text.isNotBlank())
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val inputStyle = MaterialTheme.typography.bodyMedium.copy(
        color = colors.onSurface.copy(alpha = if (enabled) 1f else .38f))
    val cursor = SolidColor(colors.primary)
    val submit = {
        val submitted = password.text.toString()
        password.clearText()
        connect(kind, name.text.toString().trim(), address.text.toString().trim(), username.text.toString().trim(), submitted)
    }
    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 24.dp)) {
        if (profile != null) ProfileLabel(profile)
        else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!compact) Text(stringResource(Res.string.stitch_settings_source_type),
                    style = MaterialTheme.typography.titleMedium)
                val group = if (compact) Modifier.background(colors.surfaceContainerLow, PanelShape).padding(2.dp)
                    else Modifier
                Row(Modifier.fillMaxWidth().selectableGroup().then(group),
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 12.dp)) {
                    for (option in ServerKind.entries) {
                        val active = option == kind
                        Surface(Modifier.weight(1f).testTag("serverKind-" + option.name)
                            .selectable(active, enabled, Role.RadioButton) { kind = option },
                            shape = if (compact) MaterialTheme.shapes.small else PanelShape,
                            border = if (compact) null else BorderStroke(if (active) 2.dp else 1.dp,
                                if (active) colors.primary else colors.outlineVariant),
                            color = if (active == compact) colors.surfaceContainerLowest else colors.surfaceContainerLow,
                            shadowElevation = if (compact && active) 1.dp else 0.dp) {
                            if (compact) {
                                Row(Modifier.heightIn(min = 44.dp).padding(6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    SourceIcon(option.mark, 14.dp)
                                    Text(option.label, style = MaterialTheme.typography.labelSmall,
                                        color = if (active) colors.onSurface else colors.onSurfaceVariant)
                                }
                            } else Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                SourceBadge(option.mark, compact = false)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(option.label, style = MaterialTheme.typography.labelLarge)
                                    Text(stringResource(Res.string.source_default_port),
                                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
        SettingsSection(Res.string.stitch_settings_source_info) {
            if (profile == null) {
                SourceField(Res.string.server_name) { field ->
                    BasicTextField(name, field.testTag("serverName"), lineLimits = TextFieldLineLimits.SingleLine,
                        enabled = enabled, textStyle = inputStyle, cursorBrush = cursor)
                }
                HorizontalDivider()
                SourceField(Res.string.server_address) { field ->
                    BasicTextField(address, field.testTag("serverAddress"),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), lineLimits = TextFieldLineLimits.SingleLine,
                        enabled = enabled, textStyle = inputStyle.copy(fontFamily = FontFamily.Monospace),
                        cursorBrush = cursor)
                    Text(stringResource(Res.string.server_address_hint), style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant)
                }
                HorizontalDivider()
                SourceField(Res.string.server_username) { field ->
                    BasicTextField(username, field.testTag("serverUsername"), lineLimits = TextFieldLineLimits.SingleLine,
                        enabled = enabled, textStyle = inputStyle, cursorBrush = cursor)
                }
                HorizontalDivider()
            }
            if (cleartext) {
                Text(stringResource(Res.string.server_http_warning),
                    Modifier.testTag("serverHttpWarning").semantics { liveRegion = LiveRegionMode.Polite },
                    color = colors.error, style = MaterialTheme.typography.bodySmall)
            }
            SourceField(Res.string.server_password) { field ->
                BasicSecureTextField(password, field.testTag("serverPassword"),
                    textObfuscationMode = TextObfuscationMode.Hidden, enabled = enabled, textStyle = inputStyle, cursorBrush = cursor)
                Text(stringResource(Res.string.settings_signin), style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
            }
        }
        if (profile == null) {
            if (compact) Text(stringResource(Res.string.stitch_settings_source_import),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            else SettingsSection(Res.string.stitch_settings_source_scope) {
                Text(stringResource(Res.string.stitch_settings_source_import), Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!compact) SettingsButton(stringResource(Res.string.cancel_label), "serverFormCancel", dismiss,
                enabled = enabled)
            SettingsButton(stringResource(if (profile == null) Res.string.stitch_settings_source_submit else Res.string.server_signin),
                "serverSubmit", submit, if (compact) Modifier.fillMaxWidth() else Modifier,
                enabled = enabled && valid, filled = true)
        }
    }
}

@Composable
private fun SourceField(label: StringResource, content: @Composable ColumnScope.(Modifier) -> Unit) {
    val caption = stringResource(label)
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    var focused by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = if (compact) 12.dp else 16.dp,
        vertical = if (compact) 8.dp else 14.dp)) {
        val column = @Composable { modifier: Modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                content(Modifier.fillMaxWidth().semantics { contentDescription = caption }
                    .onFocusChanged { focused = it.isFocused }
                    .background(if (focused) colors.focusFill else colors.surfaceContainerLow, shape)
                    .heightIn(min = if (compact) 44.dp else 36.dp)
                    .padding(horizontal = 12.dp, vertical = if (compact) 12.dp else 8.dp))
            }
        }
        if (maxWidth < 400.dp * layoutFontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(caption, style = MaterialTheme.typography.labelLarge)
                column(Modifier.fillMaxWidth())
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(caption, Modifier.width(120.dp), style = MaterialTheme.typography.labelLarge)
            column(Modifier.weight(1f))
        }
    }
}

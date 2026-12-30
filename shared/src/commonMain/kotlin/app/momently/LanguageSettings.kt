package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// Compose 1.13 has no public common locale override. Platform providers update the
// locale used by resources. Invalidating the subtree preserves remembered state.
@Composable
internal expect fun ProvideAppLanguage(language: String?, content: @Composable () -> Unit)

internal val LocalAppLanguage = staticCompositionLocalOf { "" }

@Composable
internal fun preferredMetadataLanguage(): String =
    LocalAppearance.current?.metadataLanguage?.overrideTag ?: stringResource(Res.string.language_code)

@Composable
internal fun LanguageSettings(state: AppearanceState) {
    LanguagePicker(
        Res.string.language_app, Res.string.home_ui_description, Res.string.appearance_system,
        "uiLanguage", state.uiLanguage, state.uiTemporary, state::selectUiLanguage,
    )
    HorizontalDivider()
    MetadataLanguagePicker(state)
}

@Composable
internal fun MetadataLanguagePicker(state: AppearanceState) {
    LanguagePicker(
        Res.string.stitch_settings_metadata_language, Res.string.home_metadata_description, Res.string.home_metadata_auto,
        "metadataDefault", state.metadataLanguage, state.metadataTemporary, state::selectMetadataLanguage,
    )
}

@Composable
private fun LanguagePicker(
    label: StringResource, hint: StringResource, automatic: StringResource, tag: String,
    selected: LanguageChoice, temporary: Boolean, select: (LanguageChoice) -> Unit,
) {
    val compact = LocalShellCompact.current
    val colors = MaterialTheme.colorScheme
    val title = stringResource(label)
    val detail = stringResource(hint)
    val options = LanguageChoice.entries.map { choice ->
        val name = when (choice) {
            LanguageChoice.Follow -> stringResource(automatic)
            LanguageChoice.Chinese -> "简体中文"
            LanguageChoice.English -> "English"
        }
        SelectOption(name, "$tag-" + choice.key, selected == choice, dividerBefore = choice == LanguageChoice.Chinese)
    }
    val value = options.single { it.checked }.label
    var show by remember(compact) { mutableStateOf(false) }
    val row = if (compact) Modifier.testTag(tag).clickable(role = Role.Button) { show = true } else Modifier
    Row(Modifier.fillMaxWidth().then(row).padding(horizontal = if (compact) 14.dp else 16.dp,
        vertical = if (compact) 12.dp else 14.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (compact) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(value, Modifier.widthIn(max = 100.dp), style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant)
                StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp), colors.onSurfaceVariant)
            }
        } else StitchSelect(value, tag, options, Modifier.width(148.dp * layoutFontScale.coerceIn(1f, 1.4f)),
            field = true, description = "$title · $value") { select(LanguageChoice.entries[it]) }
    }
    if (show) Dialog({ show = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().clickable(
            interactionSource = null, indication = null, onClickLabel = stringResource(Res.string.metadata_close)
        ) { show = false }, contentAlignment = Alignment.BottomCenter) {
            Surface(Modifier.widthIn(max = 520.dp).fillMaxWidth(), color = colors.surfaceContainerLowest,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        val close = stringResource(Res.string.metadata_close)
                        StitchIconButton({ show = false }, Modifier.testTag(tag + "Close").semantics { contentDescription = close }) {
                            StitchIcon(Glyph.Close)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.selectableGroup()) {
                        options.forEachIndexed { index, option ->
                            if (option.dividerBefore) HorizontalDivider()
                            Row(Modifier.fillMaxWidth().testTag(option.tag)
                                .background(if (option.checked) colors.surfaceContainerLow else colors.surfaceContainerLowest, PanelShape)
                                .selectable(option.checked, role = Role.RadioButton) {
                                    show = false
                                    select(LanguageChoice.entries[index])
                                }.heightIn(min = 48.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(option.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                if (option.checked) StitchIcon(Glyph.Check, Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
    if (temporary) Text(stringResource(Res.string.language_temporary),
        Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
}

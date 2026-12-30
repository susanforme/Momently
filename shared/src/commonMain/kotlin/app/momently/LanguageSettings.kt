package app.momently

import androidx.compose.foundation.layout.*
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
    val compact = LocalShellCompact.current
    LanguagePicker(
        Res.string.language_app, if (compact) Res.string.stitch_settings_system else Res.string.appearance_system,
        "uiLanguage", state.uiLanguage, state.uiTemporary, state::selectUiLanguage,
    )
    HorizontalDivider()
    MetadataLanguagePicker(state)
}

@Composable
internal fun MetadataLanguagePicker(state: AppearanceState) {
    val compact = LocalShellCompact.current
    LanguagePicker(
        if (compact) Res.string.stitch_settings_metadata_short else Res.string.stitch_settings_metadata_language,
        if (compact) Res.string.stitch_settings_app else Res.string.language_follow_app,
        "metadataDefault", state.metadataLanguage, state.metadataTemporary, state::selectMetadataLanguage,
    )
}

@Composable
private fun LanguagePicker(
    label: StringResource, automatic: StringResource, tag: String,
    selected: LanguageChoice, temporary: Boolean, select: (LanguageChoice) -> Unit,
) {
    val compact = LocalShellCompact.current
    val entries = listOf(LanguageChoice.Chinese, LanguageChoice.English, LanguageChoice.Follow)
    fun id(choice: LanguageChoice) = "$tag-" + choice.key
    val choices = entries.map { choice ->
        id(choice) to when (choice) {
            LanguageChoice.Follow -> stringResource(automatic)
            LanguageChoice.Chinese -> stringResource(if (compact) Res.string.stitch_settings_chinese else Res.string.metadata_chinese)
            LanguageChoice.English -> if (compact) "EN" else stringResource(Res.string.metadata_english)
        }
    }
    SettingsSegments(stringResource(label), choices, id(selected)) { key ->
        select(entries.first { id(it) == key })
    }
    if (temporary) Text(stringResource(Res.string.language_temporary),
        Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
}

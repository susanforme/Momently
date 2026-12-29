package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
        Res.string.language_app, Res.string.appearance_system, "uiLanguage",
        state.uiLanguage, state.uiTemporary, state::selectUiLanguage,
    )
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
    LanguagePicker(
        Res.string.language_metadata, Res.string.language_follow_app, "metadataDefault",
        state.metadataLanguage, state.metadataTemporary, state::selectMetadataLanguage, Res.string.language_metadata_hint,
    )
}

@Composable
private fun LanguagePicker(
    label: StringResource, automatic: StringResource, tag: String,
    selected: LanguageChoice, temporary: Boolean, select: (LanguageChoice) -> Unit, hint: StringResource? = null,
) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(label), Modifier.semantics { heading() }, style = MaterialTheme.typography.labelLarge)
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (choice in LanguageChoice.entries) {
                val active = choice == selected
                val caption = when (choice) {
                    LanguageChoice.Follow -> automatic
                    LanguageChoice.Chinese -> Res.string.metadata_chinese
                    LanguageChoice.English -> Res.string.metadata_english
                }
                Row(Modifier.heightIn(min = 48.dp).testTag("$tag-" + choice.key)
                    .selectable(active, role = Role.RadioButton, onClick = { select(choice) })
                    .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RadioButton(selected = active, onClick = null)
                    Text(stringResource(caption), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (hint != null) {
            Text(stringResource(hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (temporary) Text(stringResource(Res.string.language_temporary),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
    }
}

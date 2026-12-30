package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.media.VaultRecovery
import app.momently.media.VaultVersion
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ColumnScope.VaultRecoveryFields(
    version: VaultVersion, recovery: VaultRecovery, idle: Boolean, short: Boolean,
    request: (String, Set<String>) -> Unit,
) {
    val chosen = remember(recovery) { mutableStateMapOf<String, Unit>() }
    val fields = recovery.fields
    val date = vaultDate(version.millis)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val here = stringResource(Res.string.vault_here)
    val there = stringResource(Res.string.vault_historical)
    val header = date + " · " + version.id.take(10)
    val actions = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
            val summary = stringResource(Res.string.vault_recover_count, chosen.size, fields.size)
            Text(summary, Modifier.testTag("vaultRecoveryCount").semantics { liveRegion = LiveRegionMode.Polite })
            val warning = stringResource(Res.string.vault_recover_confirm, chosen.size)
            StitchButton({ request("$header\n$warning", chosen.keys.toSet()) },
                Modifier.testTag("vaultRecoverSelected"), enabled = idle && chosen.isNotEmpty()) {
                Text(stringResource(Res.string.vault_recover_apply))
            }
        }
    }
    // Keep the back action available. A fixed heading and footer can consume a short viewport.
    LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("vaultRecoveryFields"),
        verticalArrangement = Arrangement.spacedBy(Gap)) {
        if (short) item {
            Text(stringResource(Res.string.vault_recover_title), Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineMedium)
        }
        item {
            Text(header, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(Res.string.vault_recover_hint), color = muted)
        }
        if (fields.isEmpty()) item {
            Text(stringResource(Res.string.vault_recover_empty), Modifier.testTag("vaultRecoveryEmpty"))
        }
        itemsIndexed(fields, key = { _, field -> field.key }) { index, item ->
            val selected = item.key in chosen
            val label = listOfNotNull(item.kind?.label(), item.title, vaultFieldLabel(item.field)).joinToString(" · ")
            SettingsPanel(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().testTag("vaultField-$index")
                    .toggleable(selected, enabled = idle, role = Role.Checkbox, onValueChange = {
                        if (it) chosen[item.key] = Unit else chosen.remove(item.key)
                    }).padding(Gap), horizontalArrangement = Arrangement.spacedBy(Gap)) {
                    StitchCheckbox(selected, onCheckedChange = null, enabled = idle)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(label, style = MaterialTheme.typography.titleSmall)
                        Text(here + " · " + vaultFieldValue(item.field, item.local), color = muted)
                        Text(there + " · " + vaultFieldValue(item.field, item.remote))
                    }
                }
            }
        }
        if (short && fields.isNotEmpty()) item { actions() }
    }
    if (!short && fields.isNotEmpty()) actions()
}

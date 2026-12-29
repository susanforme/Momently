package app.momently

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Common section boundary for settings, account snapshots, backup and sync receipts. */
@Composable
internal fun SettingsPanel(modifier: Modifier = Modifier, attention: Boolean = false, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = PanelShape, color = colors.surfaceContainerLowest,
        border = BorderStroke(1.dp, if (attention) colors.secondary else colors.outlineVariant),
        content = content)
}

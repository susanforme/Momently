package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

// Every nested workflow can hold a separate guard. Leaving one dialog cannot
// re-enable shell navigation while another operation is saving data.
internal class DetailNavigation {
    private val owners = mutableStateMapOf<Any, Unit>()
    val enabled get() = owners.isEmpty()
    fun hold(owner: Any) { owners[owner] = Unit }
    fun release(owner: Any) { owners.remove(owner) }
}

internal val LocalDetailNavigation = compositionLocalOf<DetailNavigation?> { null }

@Composable
internal fun SettingsNavigationGuard(blocked: Boolean) {
    val navigation = LocalDetailNavigation.current
    if (navigation != null && blocked) {
        DisposableEffect(navigation) {
            val owner = Any()
            navigation.hold(owner)
            onDispose { navigation.release(owner) }
        }
    }
}

@Composable
internal fun SettingsDetailHeader(
    title: String,
    backLabel: String,
    onBack: () -> Unit,
    backModifier: Modifier = Modifier,
    enabled: Boolean = true,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().background(colors.surfaceContainerLowest)) {
        val compact = LocalShellCompact.current || maxWidth < 600.dp
        val ink = if (enabled) colors.onSurfaceVariant else colors.onSurface.copy(alpha = .38f)
        Column {
            Column(Modifier.fillMaxWidth().padding(horizontal = if (compact) 16.dp else 24.dp,
                vertical = if (compact) 12.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
                Row(backModifier.pointerHoverIcon(PointerIcon.Hand)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onBack)
                    .heightIn(min = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    StitchIcon(Glyph.Back, Modifier.size(if (compact) 18.dp else 16.dp), ink)
                    Text(backLabel, style = MaterialTheme.typography.labelMedium, color = ink)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f).semantics { heading() },
                        style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge)
                    action?.invoke()
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
        }
    }
}

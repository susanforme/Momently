package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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

// BoxWithConstraints attaches its back button during measurement, after parent effects start.
internal suspend fun androidx.compose.ui.focus.FocusRequester.focusAfterLayout() {
    withFrameNanos { }
    requestFocus()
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
        val stack = action != null && maxWidth < 340.dp * layoutFontScale
        Column(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()
                .padding(start = if (compact) 2.dp else 18.dp, end = if (compact) 16.dp else 24.dp)
                .padding(vertical = if (compact) 4.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(backModifier.size(if (compact) 48.dp else 32.dp).clip(CircleShape)
                        .semantics { contentDescription = backLabel }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(enabled = enabled, role = Role.Button, onClick = onBack),
                        contentAlignment = Alignment.Center) {
                        StitchIcon(Glyph.Back, Modifier.size(20.dp), ink)
                    }
                    Spacer(Modifier.width(if (compact) 2.dp else 8.dp))
                    Text(title, Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge)
                    if (!stack && action != null) {
                        Spacer(Modifier.width(12.dp))
                        action()
                    }
                }
                if (stack) Row(Modifier.align(Alignment.End)) { action() }
            }
            HorizontalDivider(color = colors.outlineVariant)
        }
    }
}

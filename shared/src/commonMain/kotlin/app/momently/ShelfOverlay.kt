package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import org.jetbrains.compose.resources.stringResource

internal class ShelfOverlay {
    var close by mutableStateOf<(() -> Unit)?>(null)
    var blocksRail by mutableStateOf(true)

    fun leavePage() {
        if (!blocksRail) close?.invoke()
    }
}

internal val LocalShelfOverlay = staticCompositionLocalOf<ShelfOverlay?> { null }
internal val LocalMovieSources = staticCompositionLocalOf<ServerStore?> { null }
internal val LocalOpenReview = compositionLocalOf<((ServerProfile, ServerBinding) -> Unit)?> { null }

@Composable
internal fun ShelfDetail(close: () -> Unit, blocksRail: Boolean = true) {
    val overlay = LocalShelfOverlay.current ?: return
    val dismiss by rememberUpdatedState(close)
    DisposableEffect(overlay, blocksRail) {
        // Only drawers cover the rail. Full-page profiles still own mobile back and search dismissal.
        overlay.blocksRail = blocksRail
        overlay.close = { dismiss() }
        onDispose {
            overlay.close = null
            overlay.blocksRail = true
        }
    }
}

@Composable
internal fun ModalRail(close: (() -> Unit)?, content: @Composable () -> Unit) {
    val blocked = if (close != null) Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false } else Modifier
    Box(blocked) {
        content()
        if (close != null) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .25f))
            .clickable(interactionSource = null, indication = null, onClick = close))
    }
}

@Composable
internal fun MovieSourceReview(movieId: String) {
    val store = LocalMovieSources.current ?: return
    val open = LocalOpenReview.current ?: return
    val colors = MaterialTheme.colorScheme
    var failed by remember(store, movieId) { mutableStateOf(false) }
    val sources by remember(store, movieId) {
        combine(store.profiles, store.movieSources(movieId)) { accounts, bindings ->
            val profiles = accounts.associateBy { it.id }
            bindings.mapNotNull { binding -> profiles[binding.profileId]?.let { it to binding } }
        }.catch { failed = true }
    }.collectAsState(emptyList())
    if (failed) Text(stringResource(Res.string.sources_failed), color = colors.error)
    for ((profile, row) in sources) {
        val difference = row.conflict || (row.played != null && row.played != row.localPlayed) ||
            (row.remoteFavorite != null && row.remoteFavorite != row.localFavorite) ||
            (row.positionTicks != null && row.positionTicks != row.localPositionTicks)
        val ink = if (difference) colors.onSecondaryContainer else colors.onSurface
        Row(
            Modifier.fillMaxWidth().background(
                if (difference) colors.secondaryContainer else colors.surfaceContainerLow, PanelShape,
            ).padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StitchIcon(if (difference) Glyph.Info else Glyph.Server, Modifier.size(18.dp), ink)
            Column(Modifier.weight(1f)) {
                Text(profile.name + " · " + profile.username, style = MaterialTheme.typography.labelLarge, color = ink)
                Text(stringResource(if (difference) Res.string.sources_differ else Res.string.sources_saved),
                    style = MaterialTheme.typography.bodySmall, color = ink)
            }
            StitchTextButton({ open(profile, row) }, Modifier.testTag("sourceReview-" + profile.id)) {
                Text(stringResource(Res.string.sources_review), color = ink)
            }
        }
    }
}

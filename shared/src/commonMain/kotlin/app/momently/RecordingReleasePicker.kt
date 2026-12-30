package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun RecordingReleasePicker(
    service: MetadataService,
    recording: String,
    choose: (RecordingRelease, TrackLocation) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    StitchTextButton({ open = !open }, Modifier.testTag("browseReleases")) {
        Text(stringResource(if (open) Res.string.metadata_close else Res.string.release_browse))
    }
    if (!open) return
    var offsets by remember { mutableStateOf(listOf(0)) }
    val start = offsets.last()
    // Keep the last successful page available even when paging fails or the network drops.
    var previous by remember { mutableStateOf<Pair<Int, ReleasePage>?>(null) }
    var page by remember(start) { mutableStateOf(previous?.takeIf { it.first == start }?.second) }
    var release by remember(start) { mutableStateOf<RecordingRelease?>(null) }
    val selected = release
    var tracks by remember(selected) { mutableStateOf<List<TrackLocation>?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var failure by remember(start, selected, retry) { mutableStateOf<Exception?>(null) }
    LaunchedEffect(start, selected, retry) {
        try {
            if (selected != null) tracks = service.positions(recording, selected.id)
            else if (page == null) page = service.releases(recording, start)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = error
        }
    }
    val result = page
    val positions = tracks
    val notice = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    if (selected != null) {
        StitchTextButton({ release = null }, Modifier.testTag("releaseChange")) { Text(stringResource(Res.string.maze_back)) }
        Text(selected.label(), style = MaterialTheme.typography.titleSmall)
    }
    if (selected == null && offsets.size > 1) {
        StitchTextButton({ offsets = offsets.dropLast(1) }, Modifier.testTag("releasePrevious")) {
            Text(stringResource(Res.string.episodes_previous))
        }
    }
    when {
        failure != null -> {
            Text(stringResource(if (failure is ProviderBusyException) Res.string.metadata_busy
                else Res.string.release_lookup_failed), notice, color = MaterialTheme.colorScheme.error)
            StitchTextButton({ retry++ }, Modifier.testTag("releaseRetry")) { Text(stringResource(Res.string.server_retry)) }
        }
        result == null || (selected != null && positions == null) -> BusyBar(Modifier.fillMaxWidth())
        selected != null -> {
            if (positions.isNullOrEmpty()) Text(stringResource(Res.string.release_no_track), notice)
            else positions.forEach { place ->
                StitchOutlinedButton({ choose(selected, place) },
                    Modifier.fillMaxWidth().testTag("trackChoice-${place.disc}-${place.track}")) {
                    Text(stringResource(Res.string.release_use_position, place.disc, place.track))
                }
            }
        }
        else -> {
            if (result.entries.isEmpty()) Text(stringResource(Res.string.release_no_results), notice)
            result.entries.forEach { candidate ->
                StitchOutlinedButton({ release = candidate }, Modifier.fillMaxWidth().testTag("releaseChoice-" + candidate.id)) {
                    Text(candidate.label())
                }
            }
            result.nextOffset?.let { next ->
                StitchTextButton({
                    previous = start to result
                    offsets = offsets + next
                }, Modifier.testTag("releaseNext")) {
                    Text(stringResource(Res.string.server_next))
                }
            }
        }
    }
}

private fun RecordingRelease.label() = listOf(album, artist, edition).filter(String::isNotBlank).joinToString(" · ")

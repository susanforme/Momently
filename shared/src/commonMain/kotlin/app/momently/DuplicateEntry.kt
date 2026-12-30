package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import app.momently.media.*
import app.momently.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal data class DuplicateEntry(
    val ids: Set<String>,
    val fields: List<Pair<StringResource, String>>,
)

private fun String.sameAs(other: String) = trim().equals(other.trim(), ignoreCase = true)

internal fun duplicateGame(games: List<Game>, title: String, platform: String, edition: String): DuplicateEntry? {
    val ids = games.filter { game ->
        val item = game.details
        item.title.sameAs(title) && item.platform.sameAs(platform) && item.edition.sameAs(edition)
    }.mapTo(mutableSetOf()) { it.id }
    if (ids.isEmpty()) return null
    return DuplicateEntry(ids, listOf(
        Res.string.game_title to title.trim(),
        Res.string.duplicate_platform to platform.trim(),
        Res.string.duplicate_edition to edition.trim(),
    ))
}

internal fun duplicateSeries(entries: List<SeriesEntry>, title: String): DuplicateEntry? {
    val ids = entries.filter { it.details.title.sameAs(title) }.mapTo(mutableSetOf()) { it.id }
    if (ids.isEmpty()) return null
    return DuplicateEntry(ids, listOf(Res.string.series_name to title.trim()))
}

internal fun duplicateSong(songs: List<Song>, draft: SongDraft): DuplicateEntry? {
    val ids = songs.filter { song ->
        val item = song.details
        item.title.sameAs(draft.title) && item.artist.sameAs(draft.artist) && item.album.sameAs(draft.album) &&
            item.disc == draft.disc && item.track == draft.track
    }.mapTo(mutableSetOf()) { it.id }
    if (ids.isEmpty()) return null
    return DuplicateEntry(ids, listOf(
        Res.string.music_title to draft.title.trim(),
        Res.string.music_main_artist to draft.artist.trim(),
        Res.string.duplicate_album to draft.album.trim(),
        Res.string.duplicate_disc to draft.disc?.toString().orEmpty(),
        Res.string.duplicate_track to draft.track?.toString().orEmpty(),
    ))
}

@Composable
internal fun DuplicateConfirmation(match: DuplicateEntry, edit: () -> Unit, keep: () -> Unit) {
    val focus = remember { FocusRequester() }
    Column(
        Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            if (event.key != Key.Escape) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyUp) edit()
            true
        }.verticalScroll(rememberScrollState()).padding(Gutter),
        verticalArrangement = Arrangement.spacedBy(Gap),
    ) {
        Text(stringResource(Res.string.duplicate_title), Modifier.testTag("duplicatePrompt").semantics { heading() },
            style = MaterialTheme.typography.titleLarge)
        Text(stringResource(Res.string.duplicate_summary, match.ids.size),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        for ((label, value) in match.fields) {
            val text = if (value.isBlank()) stringResource(Res.string.duplicate_unset) else value
            Text(stringResource(Res.string.duplicate_value, stringResource(label), text),
                style = MaterialTheme.typography.titleSmall)
        }
        Text(stringResource(Res.string.duplicate_separate))
        StitchButton(edit, Modifier.fillMaxWidth().focusRequester(focus).testTag("duplicateContinue")) {
            Text(stringResource(Res.string.continue_edit))
        }
        StitchOutlinedButton(keep, Modifier.fillMaxWidth().testTag("duplicateKeep")) {
            Text(stringResource(Res.string.duplicate_keep))
        }
        LaunchedEffect(match) { focus.requestFocus() }
    }
}

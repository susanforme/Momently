package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.MetadataCandidate
import app.momently.media.ProviderId
import app.momently.resources.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun LibraryMatchDialog(state: LibraryMatcher, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val intro = !state.started || state.scanFailed
    val retry = state.rows.any { it.issue == MatchIssue.Failed || it.issue == MatchIssue.CoverFailed }
    StitchAlertDialog(
        modifier = Modifier.testTag("matchLibraryDialog"),
        onDismissRequest = { if (state.running) state.pause() else close() },
        title = { Text(stringResource(Res.string.match_library)) },
        scrollBody = false,
        text = {
            LazyColumn(Modifier.fillMaxWidth().testTag("matchResults"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.started || state.running || state.scanFailed) item { MatchStatus(state) }
                if (intro && !state.running) item { MatchIntro(state) }
                // Review ambiguous titles before listing entries that need no decision.
                val (choices, others) = state.rows.partition { it.issue == MatchIssue.Choice }
                if (choices.isNotEmpty()) item {
                    Text(stringResource(Res.string.match_choice, choices.size), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.labelLarge)
                }
                items(choices + others, key = { "${it.target.ref.kind}:${it.target.ref.id}" }) { row ->
                    MatchEntry(row, !state.running, skip = { state.skip(row) }) { candidate ->
                        scope.launch { state.choose(row, candidate) }
                    }
                }
            }
        },
        dismissButton = {
            if (!state.running) StitchTextButton(close, Modifier.testTag("matchClose")) {
                Text(stringResource(Res.string.metadata_close))
            }
        },
        confirmButton = {
            when {
                state.running -> StitchOutlinedButton(state::pause, Modifier.testTag("matchPause"), enabled = !state.paused) {
                    Text(stringResource(if (state.paused) Res.string.match_pausing else Res.string.match_pause))
                }
                intro -> StitchButton({ scope.launch { state.run() } }, Modifier.testTag("matchStart")) {
                    Text(stringResource(if (state.scanFailed) Res.string.library_retry else Res.string.match_start))
                }
                state.paused -> StitchButton({ scope.launch { state.run() } }, Modifier.testTag("matchResume")) {
                    Text(stringResource(Res.string.match_resume))
                }
                retry -> StitchButton({ scope.launch { state.run(retry = true) } }, Modifier.testTag("matchRetry")) {
                    Text(stringResource(Res.string.fill_retry))
                }
                else -> Unit
            }
        },
    )
}

@Composable
private fun MatchIntro(state: LibraryMatcher) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
        Text(stringResource(Res.string.match_intro))
        Text(stringResource(Res.string.match_help))
        if (state.steamAvailable) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("matchSteam")
                .toggleable(state.useSteam, enabled = !state.running, role = Role.Switch) { state.useSteam = it },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap)) {
                Text(stringResource(Res.string.match_steam), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                StitchSwitch(state.useSteam, null, enabled = !state.running)
            }
        }
        Text(stringResource(if (state.autoCovers) Res.string.match_covers_on else Res.string.match_covers_off),
            style = MaterialTheme.typography.bodySmall, color = muted)
        if (!state.tmdbConnected) Text(stringResource(Res.string.match_tmdb),
            style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

@Composable
private fun MatchStatus(state: LibraryMatcher) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(Gap)) {
        when {
            state.scanFailed -> Text(stringResource(Res.string.metadata_load_error), color = colors.error)
            state.total == 0 && !state.running -> Text(stringResource(Res.string.match_empty))
            state.total == 0 -> BusyBar(Modifier.fillMaxWidth())
            else -> {
                if (state.processed < state.total) {
                    Text(stringResource(Res.string.match_progress, state.processed, state.total))
                    StitchProgress(Modifier.fillMaxWidth().testTag("matchProgress")) { state.processed.toFloat() / state.total }
                } else if (state.running) BusyBar(Modifier.fillMaxWidth())
                Text(stringResource(Res.string.match_results, state.linked, state.covers, state.skipped),
                    style = MaterialTheme.typography.labelLarge)
                if (state.noSource > 0) Text(stringResource(Res.string.match_no_source, state.noSource))
                if (state.rateLimited) Text(stringResource(Res.string.fill_wait), color = colors.error)
                if (state.paused && !state.running) Text(stringResource(Res.string.match_paused),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun MatchEntry(row: MatchRow, enabled: Boolean, skip: () -> Unit, choose: (MetadataCandidate) -> Unit) {
    val target = row.target
    val caption = listOfNotNull(target.ref.kind.label(), target.year?.toString(), target.platform, target.edition)
        .joinToString(" · ")
    val issue = when (row.issue) {
        MatchIssue.Choice -> null
        MatchIssue.NoMatch -> Res.string.match_no_match
        MatchIssue.Failed -> Res.string.match_failed
        MatchIssue.Changed -> Res.string.match_changed
        MatchIssue.Duplicate -> Res.string.match_duplicate
        MatchIssue.CoverFailed -> Res.string.match_cover_failed
    }
    SettingsPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(Gap)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(target.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                    Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (issue == null) {
                    val skipLabel = stringResource(Res.string.server_skip)
                    StitchTextButton(skip, Modifier.testTag("matchSkip-${target.ref.id}")
                        .semantics { contentDescription = "$skipLabel · ${target.title}" }, enabled = enabled) {
                        Text(skipLabel)
                    }
                }
            }
            if (issue != null) Text(stringResource(issue), style = MaterialTheme.typography.bodySmall,
                color = if (row.issue == MatchIssue.Failed || row.issue == MatchIssue.CoverFailed)
                    MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            else row.candidates.forEach { candidate ->
                MatchCandidate(target.ref.id, candidate, enabled) { choose(candidate) }
            }
        }
    }
}

@Composable
private fun MatchCandidate(id: String, candidate: MetadataCandidate, enabled: Boolean, choose: () -> Unit) {
    val browser = LocalUriHandler.current
    var failed by remember(candidate) { mutableStateOf(false) }
    val caption = listOfNotNull(candidate.provider.label, candidate.externalId, candidate.screen?.date,
        candidate.screen?.original?.takeIf { it != candidate.title }).filter { it.isNotBlank() }.joinToString(" · ")
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val link = stringResource(Res.string.metadata_link)
    StitchOutlinedButton(choose, Modifier.fillMaxWidth().testTag("matchChoose-$id-${candidate.provider.name}-${candidate.externalId}")
        .semantics { contentDescription = "$link · ${candidate.title} · $caption" }, enabled = enabled) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap)) {
                Text(candidate.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text(link, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Text(caption, style = MaterialTheme.typography.bodySmall, color = muted)
            if (candidate.description.isNotBlank()) Text(candidate.description, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
    if (candidate.sourceUrl.startsWith("https://")) {
        val open = stringResource(Res.string.metadata_source, candidate.provider.label)
        StitchTextButton({ failed = runCatching { browser.openUri(candidate.sourceUrl) }.isFailure },
            Modifier.semantics { contentDescription = "$open · ${candidate.title} · ${candidate.externalId}" }) {
            Text(open)
        }
        if (candidate.provider == ProviderId.TVMAZE) Text(stringResource(Res.string.metadata_tv_license),
            style = MaterialTheme.typography.bodySmall, color = muted)
        if (failed) Text(stringResource(Res.string.metadata_browse_failed),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
    }
}

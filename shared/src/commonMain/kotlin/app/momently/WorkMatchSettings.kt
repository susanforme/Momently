package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

private object MatchSettingsBack : NavigationEventInfo()

@Composable
internal fun MatchMode.matchLabel() = stringResource(when (this) {
    MatchMode.SMART -> Res.string.work_match_smart
    MatchMode.STRICT -> Res.string.work_match_strict
    MatchMode.CUSTOM -> Res.string.work_match_custom
})

@Composable
private fun MatchField.label(kind: MediaKind) = stringResource(when (this) {
    MatchField.YEAR -> Res.string.work_match_year
    MatchField.CREATOR -> when (kind) {
        MediaKind.MOVIE -> Res.string.work_match_director
        MediaKind.GAME -> Res.string.work_match_developer
        MediaKind.SERIES -> Res.string.work_match_creator
        MediaKind.MUSIC -> Res.string.work_match_artist
    }
    MatchField.COUNTRY -> Res.string.work_match_country
    MatchField.ALBUM -> Res.string.work_match_album
    MatchField.TRACK -> Res.string.work_match_track
})

@Composable
private fun MatchingRules(preferences: MatchPreferences) {
    val policy = preferences.policy
    SettingsSection(Res.string.work_match_rules, action = {
        SettingsAction(stringResource(Res.string.work_match_reset), "matchingReset",
            enabled = policy != MatchPolicy()) { preferences.change(MatchPolicy()) }
    }) {
        SettingsSegments(stringResource(Res.string.work_match_mode),
            MatchMode.entries.map { "matchMode$it" to it.matchLabel() }, "matchMode${policy.mode}",
            note = stringResource(when (policy.mode) {
                MatchMode.SMART -> Res.string.work_match_smart_note
                MatchMode.STRICT -> Res.string.work_match_strict_note
                MatchMode.CUSTOM -> Res.string.work_match_custom_note
            })) { id ->
            preferences.change(policy.copy(mode = MatchMode.entries.first { id == "matchMode$it" }))
        }
        HorizontalDivider()
        SettingsSegments(stringResource(Res.string.work_match_prompt), listOf(
            "matchingAsk" to stringResource(Res.string.work_match_ask),
            "matchingKeep" to stringResource(Res.string.work_match_keep),
        ), if (policy.ask) "matchingAsk" else "matchingKeep",
            note = stringResource(Res.string.work_match_prompt_note), enabled = policy.mode != MatchMode.STRICT) {
            preferences.change(policy.copy(ask = it == "matchingAsk"))
        }
    }
}

@Composable
private fun MatchingFields(preferences: MatchPreferences) {
    val policy = preferences.policy
    var kind by rememberSaveable { mutableStateOf(MediaKind.MOVIE) }
    val available = matchFields(kind)
    val selected = policy.fields[kind] ?: available
    fun save(fields: List<MatchField>) {
        preferences.change(policy.copy(fields = policy.fields + (kind to fields)))
    }
    SettingsSection(Res.string.work_match_fields) {
        SettingsSegments(stringResource(Res.string.work_match_kind),
            MediaKind.entries.map { "matchKind$it" to it.label() }, "matchKind$kind",
            note = stringResource(Res.string.work_match_order)) { id ->
            kind = MediaKind.entries.first { id == "matchKind$it" }
        }
        for (field in selected + (available - selected.toSet())) key(kind, field) {
            val index = selected.indexOf(field)
            val tag = "matchField$kind-$field"
            val label = field.label(kind)
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).heightIn(min = 48.dp).testTag(tag)
                    .toggleable(index >= 0, role = Role.Checkbox) {
                        save(if (it) selected + field else selected - field)
                    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StitchCheckbox(index >= 0, null)
                    Text(label, style = MaterialTheme.typography.labelLarge)
                }
                if (index >= 0 && selected.size > 1) for (delta in listOf(-1, 1)) {
                    val move = stringResource(if (delta < 0) Res.string.data_up else Res.string.data_down, label)
                    StitchIconButton({
                        val next = selected.toMutableList()
                        next.add(index + delta, next.removeAt(index))
                        save(next)
                    }, Modifier.testTag("$tag-" + if (delta < 0) "up" else "down")
                        .semantics { contentDescription = move }, enabled = index + delta in selected.indices) {
                        Text(if (delta < 0) "↑" else "↓", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
    }
}

internal suspend fun MediaLibrary.scanDuplicates(policy: MatchPolicy): List<WorkPair> = withContext(Dispatchers.Default) {
    val context = enrichment.readDuplicateContext()
    val works = buildList<WorkKey> {
        movies.entries.first().forEach { add(it.workKey()) }
        games.games.first().forEach { add(it.workKey()) }
        series.entries.first().forEach { add(it.workKey()) }
        music.songs.first().forEach { add(it.workKey()) }
    }.map { key -> with(context) { key.linked() } }
    scanWorkMatches(works, policy, limit = MAX_WORK_PAIRS + 1)
}

@Composable
internal fun WorkMatchSettings(library: MediaLibrary, open: (MediaHit) -> Unit, back: () -> Unit) {
    val preferences = checkNotNull(LocalAppearance.current).matching
    val policy = preferences.policy
    val preview = LocalLibrarySearch.current?.hit != null
    var scan by remember(library, policy) { mutableIntStateOf(0) }
    var results by remember(library, policy) { mutableStateOf<List<WorkPair>?>(null) }
    var failed by remember(library, policy) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.focusAfterLayout() }
    if (LocalNavigationEventDispatcherOwner.current != null && !preview) {
        NavigationBackHandler(state = rememberNavigationEventState(MatchSettingsBack), onBackCompleted = back)
    }
    // A detail preview can change or delete either entry. Refresh the snapshot on return.
    LaunchedEffect(library, policy, scan, preview) {
        if (scan == 0 || preview) return@LaunchedEffect
        try {
            results = library.scanDuplicates(policy)
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            results = null
            failed = true
        }
    }
    val busy = scan > 0 && results == null && !failed
    val pairs = results.orEmpty()
    val inset = if (LocalShellCompact.current) 16.dp else 24.dp
    Column(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (it.key != Key.Escape || preview) false else {
            if (it.type == KeyEventType.KeyDown) back()
            true
        }
    }, horizontalAlignment = Alignment.CenterHorizontally) {
        SettingsDetailHeader(stringResource(Res.string.work_match_title), stringResource(Res.string.server_up),
            back, Modifier.testTag("matchingBack").focusRequester(focus))
        HorizontalDivider()
        if (preferences.failed) Text(stringResource(Res.string.work_match_failed),
            Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error)
        LazyColumn(Modifier.widthIn(max = DesktopSettingsMaxWidth).fillMaxWidth().testTag("matchingContent"),
            contentPadding = PaddingValues(inset), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item("rules") { MatchingRules(preferences) }
            if (policy.mode == MatchMode.CUSTOM) item("fields") { MatchingFields(preferences) }
            item("scan") {
                SettingsSection(Res.string.work_match_library, action = {
                    SettingsAction(stringResource(if (scan == 0) Res.string.work_match_scan else Res.string.work_match_again),
                        "matchingScan", filled = true, enabled = !busy) {
                        failed = false
                        results = null
                        scan++
                    }
                }) {
                    Text(stringResource(Res.string.work_match_note), Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium)
                    if (busy) BusyBar(Modifier.fillMaxWidth())
                    if (failed || results != null) Text(when {
                        failed -> stringResource(Res.string.work_match_error)
                        pairs.isEmpty() -> stringResource(Res.string.work_match_none)
                        pairs.size > MAX_WORK_PAIRS -> stringResource(Res.string.work_match_limit, MAX_WORK_PAIRS)
                        else -> stringResource(Res.string.work_match_total, pairs.size)
                    }, Modifier.testTag("matchingResult").padding(horizontal = 16.dp).padding(bottom = 16.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelLarge,
                        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
            }
            itemsIndexed(pairs.take(MAX_WORK_PAIRS)) { index, pair -> MatchPairRow(index, pair, open) }
        }
    }
}

@Composable
private fun MatchPairRow(index: Int, pair: WorkPair, open: (MediaHit) -> Unit) {
    val status = when (pair.match) {
        WorkMatch.SAME -> Res.string.work_match_same
        WorkMatch.LIKELY -> Res.string.work_match_likely
        WorkMatch.POSSIBLE -> Res.string.work_match_possible
        WorkMatch.CONFLICT -> Res.string.work_match_conflict
        WorkMatch.DIFFERENT -> return
    }
    SettingsPanel(Modifier.fillMaxWidth(), attention = pair.match == WorkMatch.CONFLICT) {
        Column {
            Text(pair.first.kind.label() + " · " + stringResource(status),
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp).semantics { heading() },
                color = if (pair.match == WorkMatch.CONFLICT) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            listOf(pair.first, pair.second).forEachIndexed { position, work ->
                val disc = work.disc?.let { stringResource(Res.string.duplicate_disc) + " " + it }
                val track = work.track?.let { stringResource(Res.string.duplicate_track) + " " + it }
                val detail = buildList {
                    work.year?.let { add(it.toString()) }
                    addAll(listOf(work.creator, work.country, work.platform, work.edition, work.album).filter { it.isNotBlank() })
                    addAll(listOfNotNull(disc, track))
                    work.external.forEach { (source, id) -> add("${source.label} $id") }
                    add("#" + work.id.takeLast(8))
                }.joinToString(" · ")
                HorizontalDivider()
                SettingsEntry(work.title, "matchPair$index-$position", detail) {
                    open(MediaHit(work.kind, work.id, work.title, detail))
                }
            }
        }
    }
}

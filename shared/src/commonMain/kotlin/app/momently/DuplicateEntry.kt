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
    val matches: List<WorkPair>,
    val fields: List<Pair<StringResource, String>>,
) {
    val ids = matches.mapTo(mutableSetOf()) { it.first.id }
    val blocked = matches.any { pair ->
        pair.match == WorkMatch.SAME || pair.match == WorkMatch.CONFLICT &&
            pair.first.external.any { (provider, id) -> id.isNotBlank() && id == pair.second.external[provider] }
    }
}

internal val LocalOpenDuplicate = staticCompositionLocalOf<((String) -> Unit)?> { null }

internal data class DuplicateContext(
    val policy: MatchPolicy = MatchPolicy(),
    val source: MetadataCandidate? = null,
    val external: Map<MediaRef, Map<ProviderId, String>> = emptyMap(),
    val editedId: String? = null,
    val metadata: Map<MediaRef, List<MetadataCandidate>> = emptyMap(),
    val roles: Map<String, Set<String>> = emptyMap(),
    val ready: Boolean = true,
) {
    fun WorkKey.linked(): WorkKey {
        if (id.isEmpty()) return this
        val ref = MediaRef(kind, id)
        val enriched = withSources(metadata[ref].orEmpty())
        val ids = this@DuplicateContext.external[ref]
        val gameRoles = if (kind == MediaKind.GAME) this@DuplicateContext.roles[id] else null
        if (ids == null && gameRoles == null) return enriched
        return enriched.copy(external = enriched.external + ids.orEmpty(), roles = gameRoles ?: enriched.roles)
    }

    fun check(
        entries: Sequence<WorkKey>,
        draft: WorkKey,
        fields: List<Pair<StringResource, String>>,
    ): DuplicateEntry? {
        if (policy.mode == MatchMode.STRICT && source == null && editedId == null) return null
        val key = draft.copy(id = editedId.orEmpty()).linked().withSource(source)
        val matches = entries.filter { it.id != editedId }.mapNotNull {
            val entry = it.linked()
            val match = matchWorks(entry, key, policy)
            when {
                match == WorkMatch.DIFFERENT -> null
                !policy.ask && (match == WorkMatch.LIKELY || match == WorkMatch.POSSIBLE) -> null
                else -> WorkPair(entry, key, match)
            }
        }.sortedBy { it.match }.toList()
        return if (matches.isEmpty()) null else DuplicateEntry(matches, fields)
    }
}

internal suspend fun EnrichmentStore.readDuplicateContext() = DuplicateContext(
    external = matchIdentities(), metadata = workMetadata(), roles = gameRoles(),
)

@Composable
internal fun duplicateContext(
    source: MetadataCandidate?, editedId: String?, emptyLibrary: Boolean = false,
): DuplicateContext {
    val policy = currentMatchPolicy
    // A first entry has no candidates to review. Saving the source still checks the database.
    if (editedId == null && emptyLibrary) return DuplicateContext(policy, source)
    if (source == null && editedId == null && (!policy.ask || policy.mode == MatchMode.STRICT)) {
        return DuplicateContext(policy)
    }
    val store = LocalSources.current.store
    val data by produceState(initialValue = DuplicateContext(ready = false), store) {
        try {
            value = store.readDuplicateContext()
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // The repository still checks ownership transactionally when saving a source.
            value = DuplicateContext()
        }
    }
    return data.copy(policy = policy, source = source, editedId = editedId)
}

internal fun duplicateMovie(movies: List<Movie>, draft: WorkKey, context: DuplicateContext) =
    context.check(movies.asSequence().map { it.workKey() }, draft, buildList {
        add(Res.string.movie_title to draft.title.trim())
        draft.year?.let { add(Res.string.release_year to it.toString()) }
        if (draft.creator.isNotBlank()) add(Res.string.movie_directors to draft.creator.trim())
    })

internal fun duplicateGame(
    games: List<Game>, title: String, platform: String, edition: String, context: DuplicateContext = DuplicateContext(),
    year: Int? = null, developer: String = "", customTitle: String = "",
) = context.check(games.asSequence().map { it.workKey() },
    WorkKey(MediaKind.GAME, title, aliases = setOf(customTitle), year = year,
        creator = developer, platform = platform, edition = edition),
    listOf(
        Res.string.game_title to title.trim(),
        Res.string.duplicate_platform to platform.trim(),
        Res.string.duplicate_edition to edition.trim(),
    ))

internal fun duplicateSeries(entries: List<SeriesEntry>, title: String, context: DuplicateContext = DuplicateContext()) =
    context.check(entries.asSequence().map { it.workKey() }, WorkKey(MediaKind.SERIES, title),
        listOf(Res.string.series_name to title.trim()))

internal fun duplicateSong(songs: List<Song>, draft: SongDraft, context: DuplicateContext = DuplicateContext()) =
    context.check(songs.asSequence().map { it.workKey() }, draft.workKey(), listOf(
        Res.string.music_title to draft.title.trim(),
        Res.string.music_main_artist to draft.artist.trim(),
        Res.string.duplicate_album to draft.album.trim(),
        Res.string.duplicate_disc to draft.disc?.toString().orEmpty(),
        Res.string.duplicate_track to draft.track?.toString().orEmpty(),
    ))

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
        val open = LocalOpenDuplicate.current
        var visible by remember(match) { mutableIntStateOf(5) }
        for (pair in match.matches.take(visible)) {
            val item = pair.first
            val label = listOfNotNull(item.title, item.year?.toString(), item.creator, item.album,
                item.platform, item.edition).filter { it.isNotBlank() }.joinToString(" · ")
            for ((provider, id) in item.external) {
                val other = pair.second.external[provider] ?: continue
                val detail = if (id == other) id else "$id ≠ $other"
                Text(provider.label + " · " + detail, style = MaterialTheme.typography.labelMedium)
            }
            if (open == null) Text(label)
            else StitchOutlinedButton({ open(item.id) }, Modifier.fillMaxWidth().testTag("duplicateOpen-" + item.id)) {
                Text(stringResource(Res.string.duplicate_open, label))
            }
        }
        if (visible < match.matches.size) StitchTextButton({ visible += 5 }) {
            Text(stringResource(Res.string.duplicate_more, match.matches.size - visible))
        }
        Text(stringResource(when {
            match.blocked -> Res.string.duplicate_linked
            match.matches.any { it.match == WorkMatch.CONFLICT } -> Res.string.duplicate_conflicting
            else -> Res.string.duplicate_separate
        }))
        StitchButton(edit, Modifier.fillMaxWidth().focusRequester(focus).testTag("duplicateContinue")) {
            Text(stringResource(Res.string.continue_edit))
        }
        if (!match.blocked) StitchOutlinedButton(keep, Modifier.fillMaxWidth().testTag("duplicateKeep")) {
            Text(stringResource(Res.string.duplicate_keep))
        }
        LaunchedEffect(match) { focus.requestFocus() }
    }
}

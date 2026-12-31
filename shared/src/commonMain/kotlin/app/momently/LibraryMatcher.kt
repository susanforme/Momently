package app.momently

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.momently.data.*
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.*
import org.jetbrains.compose.resources.stringResource

internal enum class MatchIssue { Choice, NoMatch, Failed, Changed, Duplicate, CoverFailed }

internal data class MatchRow(
    val target: MatchTarget, val issue: MatchIssue,
    val candidates: List<MetadataCandidate> = emptyList(),
    val selection: MetadataCandidate? = null,
)

/** One explicit authorization covers one finite snapshot. Closing never schedules a background scan. */
internal class LibraryMatcher(
    private val sources: EntrySources, private val data: DataPreferences, private val language: String,
) {
    val autoCovers get() = data.autoCovers
    val steamAvailable get() = data[MediaKind.GAME].isNotEmpty()
    var useSteam by mutableStateOf(steamAvailable)
    var tmdbConnected by mutableStateOf(data.tmdbConnected)
        private set
    var started by mutableStateOf(false)
        private set
    var running by mutableStateOf(false)
        private set
    var paused by mutableStateOf(false)
        private set
    var rateLimited by mutableStateOf(false)
        private set
    var scanFailed by mutableStateOf(false)
        private set
    var total by mutableIntStateOf(0)
        private set
    var processed by mutableIntStateOf(0)
        private set
    var linked by mutableIntStateOf(0)
        private set
    var covers by mutableIntStateOf(0)
        private set
    var skipped by mutableIntStateOf(0)
        private set
    var noSource by mutableIntStateOf(0)
        private set
    val rows = mutableStateListOf<MatchRow>()
    private val queue = ArrayDeque<MatchTarget>()
    private val retries = ArrayDeque<MatchRow>()

    suspend fun checkConnection() {
        tmdbConnected = try {
            sources.service.hasTmdbToken()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { false }
    }

    private fun providers(kind: MediaKind) = buildList {
        if (kind == MediaKind.GAME && useSteam && steamAvailable) add(ProviderId.STEAM)
        addAll(data[kind].filter { it != ProviderId.TMDB || tmdbConnected })
    }

    fun pause() { if (running) paused = true }

    fun skip(row: MatchRow) {
        if (!running && row.issue == MatchIssue.Choice && rows.remove(row)) skipped++
    }

    suspend fun run(retry: Boolean = false) {
        if (running || (started && !paused && !retry)) return
        running = true
        paused = false
        rateLimited = false
        try {
            if (!started) {
                scanFailed = false
                checkConnection()
                try {
                    queue.addAll(sources.store.matchTargets())
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    scanFailed = true
                    return
                }
                total = queue.size
                started = true
            } else if (retry && retries.isEmpty()) {
                retries.addAll(rows.filter { it.issue == MatchIssue.Failed || it.issue == MatchIssue.CoverFailed })
            }
            while (!paused && (queue.isNotEmpty() || retries.isNotEmpty())) {
                currentCoroutineContext().ensureActive()
                if (queue.isNotEmpty()) {
                    process(queue.first())
                    queue.removeFirst()
                    processed++
                } else {
                    val row = retries.removeFirst()
                    if (rows.remove(row)) process(row.target, row.selection, row.issue == MatchIssue.CoverFailed)
                }
            }
        } finally {
            paused = queue.isNotEmpty() || retries.isNotEmpty()
            running = false
        }
    }

    suspend fun choose(row: MatchRow, candidate: MetadataCandidate) {
        if (running || row.issue != MatchIssue.Choice || candidate !in row.candidates || !rows.remove(row)) return
        running = true
        rateLimited = false
        try {
            process(row.target, candidate)
        } finally {
            paused = queue.isNotEmpty() || retries.isNotEmpty()
            running = false
        }
    }

    private suspend fun process(target: MatchTarget, selected: MetadataCandidate? = null, coverOnly: Boolean = false) {
        val kind = target.ref.kind
        val enabled = providers(kind)
        if (enabled.none { it != ProviderId.WIKIDATA || target.wikiId == null }) {
            noSource++
            return
        }
        var committed = coverOnly
        try {
            if (!coverOnly) {
                val choice = selected ?: run {
                    val plan = sources.service.findLibraryMatch(target, enabled, language)
                    if (!plan.automatic) {
                        val issue = if (plan.candidates.isEmpty()) MatchIssue.NoMatch else MatchIssue.Choice
                        rows.add(MatchRow(target, issue, plan.candidates))
                        return
                    }
                    plan.candidates.single()
                }
                val candidate = if (choice.provider == ProviderId.TMDB) {
                    val details = sources.service.tmdbDetails(kind, choice)
                    require(details.externalId == choice.externalId && details.provider == choice.provider)
                    val actual = details.screen?.date?.take(4)?.toIntOrNull()
                    if (selected == null && actual != null && target.year != null && actual != target.year) {
                        rows.add(MatchRow(target, MatchIssue.Choice, listOf(details)))
                        return
                    }
                    details
                } else choice
                currentCoroutineContext().ensureActive()
                if (candidate.provider !in providers(kind)) {
                    noSource++
                    return
                }
                try {
                    sources.store.linkMatch(target, candidate)
                } catch (e: CancellationException) { throw e }
                catch (_: IllegalStateException) {
                    rows.add(MatchRow(target, MatchIssue.Changed))
                    return
                }
                committed = true
                linked++
            }
            // Temporary previews (FreeToGame and Commons) belong to visible cards only.
            if (autoCovers && enabled.any { it == ProviderId.STEAM || it == ProviderId.TMDB || it == ProviderId.TVMAZE }) {
                val image = sources.loadCover(target.ref, enabled.toSet() - ProviderId.FREETOGAME)
                if (image != null) covers++
            }
        } catch (e: CancellationException) { throw e }
        catch (_: AlreadyLinked) { rows.add(MatchRow(target, MatchIssue.Duplicate)) }
        catch (e: Exception) {
            if (e is ProviderBusyException) {
                paused = true
                rateLimited = true
            }
            rows.add(MatchRow(target, if (committed) MatchIssue.CoverFailed else MatchIssue.Failed, selection = selected))
        }
    }
}

@Composable
internal fun LibraryMatchAction(enabled: Boolean = true, onClose: () -> Unit = {}) {
    val data = LocalAppearance.current?.data ?: return
    var open by remember(data) { mutableStateOf(false) }
    StitchTextButton({ open = true }, Modifier.testTag("openLibraryMatch"), enabled = enabled) {
        androidx.compose.material3.Text(stringResource(Res.string.match_library))
    }
    if (open) {
        val sources = LocalSources.current
        val language = preferredMetadataLanguage()
        val state = remember(sources, data, language) { LibraryMatcher(sources, data, language) }
        LaunchedEffect(state) { state.checkConnection() }
        LibraryMatchDialog(state) { open = false; onClose() }
    }
}

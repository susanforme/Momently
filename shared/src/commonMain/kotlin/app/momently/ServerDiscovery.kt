package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private const val PAGES_PER_CHECK = 20

private class DiscoveryPage(
    val offset: Int,
    val end: Int,
    val new: Int,
    val review: Int,
    val conflicts: Int,
    val example: String,
)

// Keep only the small page summaries. An actual import always re-reads the selected page.
private class Discovery {
    val pages = mutableStateListOf<DiscoveryPage>()
    private val seen = mutableSetOf<Pair<MediaKind, String>>()
    var checked by mutableIntStateOf(0)
    var total by mutableStateOf<Int?>(null)
    var complete by mutableStateOf(false)
    var busy by mutableStateOf(true)
    var failure by mutableStateOf<StringResource?>(null)

    fun accept(page: ImportPage) {
        val rows = page.rows
        val end = checked + rows.size
        if (end < checked || page.nextOffset != null && (rows.isEmpty() || page.nextOffset != end) ||
            rows.any { !seen.add(it.item.kind to it.item.id) }
        ) throw ServerFailure(ServerError.STALE)
        val count = page.total
        if (count != null && total != null && count != total) throw ServerFailure(ServerError.STALE)
        total = count ?: total
        total?.let {
            if (end > it || (page.nextOffset == null) != (end == it)) throw ServerFailure(ServerError.STALE)
        }
        val unlinked = rows.filter { it.match != MatchKind.LINKED }
        if (unlinked.isNotEmpty()) {
            val new = unlinked.count { it.match == MatchKind.NEW }
            val conflicts = unlinked.count { it.match == MatchKind.CONFLICT }
            pages += DiscoveryPage(checked, end, new, unlinked.size - new - conflicts, conflicts,
                unlinked.take(3).joinToString(" · ") { it.item.title })
        }
        checked = end
        complete = page.nextOffset == null
    }
}

@Composable
internal fun ServerDiscovery(
    manager: ServerManager, profile: ServerProfile, view: ServerView, dismiss: () -> Unit, preview: (Int) -> Unit,
) {
    var retry by remember { mutableIntStateOf(0) }
    val report = remember(manager, profile, view, retry) { Discovery() }
    var batch by remember(report) { mutableIntStateOf(0) }
    LaunchedEffect(report, batch) {
        try {
            repeat(PAGES_PER_CHECK) {
                ensureActive()
                report.accept(manager.discover(profile, view, report.checked))
                if (report.complete) return@LaunchedEffect
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            report.failure = when ((failure as? ServerFailure)?.reason) {
                ServerError.AUTH -> Res.string.server_expired
                ServerError.ACCOUNT -> Res.string.server_mismatch
                ServerError.FORBIDDEN -> Res.string.server_denied
                ServerError.OFFLINE -> Res.string.server_network_error
                ServerError.STALE -> Res.string.server_discovery_changed
                else -> Res.string.server_response
            }
        } finally {
            report.busy = false
        }
    }
    Dialog(onDismissRequest = dismiss) {
        StitchDialogSurface(Modifier.widthIn(max = 560.dp).fillMaxWidth(), shape = PanelShape) {
            Column(Modifier.padding(Gutter), verticalArrangement = Arrangement.spacedBy(Gap)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(view.name, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    StitchTextButton(dismiss, Modifier.testTag("discoveryClose")) {
                        Text(stringResource(if (report.busy) Res.string.cancel_label else Res.string.metadata_close))
                    }
                }
                if (report.busy) BusyBar(Modifier.fillMaxWidth())
                LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(Gap)) {
                    item {
                        ProfileLabel(profile)
                        Text(stringResource(Res.string.server_discovery_scope), style = MaterialTheme.typography.bodySmall)
                    }
                    item {
                        val progress = report.checked.toString() + report.total?.let { " / $it" }.orEmpty()
                        Text(stringResource(Res.string.server_discovery_progress, progress),
                            Modifier.testTag("discoveryProgress").semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    val problem = report.failure
                    when {
                        problem != null -> item {
                            Text(stringResource(problem), color = MaterialTheme.colorScheme.error)
                            StitchTextButton({ retry++ }, Modifier.testTag("discoveryRetry")) {
                                Text(stringResource(Res.string.server_refresh))
                            }
                        }
                        report.complete && report.pages.isEmpty() -> item {
                            Text(stringResource(Res.string.server_discovery_none), Modifier.testTag("discoveryNone"))
                        }
                        !report.busy && !report.complete -> item {
                            StitchOutlinedButton({ report.busy = true; batch++ }, Modifier.testTag("discoveryContinue")) {
                                Text(stringResource(Res.string.server_discovery_continue))
                            }
                        }
                    }
                    if (problem == null) items(report.pages, key = { it.offset }) { page ->
                        SettingsPanel(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(Gap), verticalArrangement = Arrangement.spacedBy(Gap)) {
                                Text(stringResource(Res.string.server_discovery_counts, page.new, page.review, page.conflicts),
                                    style = MaterialTheme.typography.titleSmall)
                                Text(page.example, maxLines = 2)
                                StitchOutlinedButton({ preview(page.offset) }, Modifier.testTag("discoveryReview-" + page.offset),
                                    enabled = !report.busy) {
                                    Text(stringResource(Res.string.server_discovery_review, page.offset + 1, page.end))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

package app.momently

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.data.*
import app.momently.media.*
import app.momently.resources.*
import kotlin.time.Clock
import kotlinx.coroutines.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal class CoverReview(
    private val batch: CoverBatch, private val service: MetadataService, private val language: String? = null,
) {
    var offers by mutableStateOf(emptyList<CoverOffer>())
    var selected by mutableStateOf(emptySet<CoverOffer>())
    var permissions by mutableStateOf(emptySet<CoverOffer>())
    val done = mutableStateListOf<CoverOffer>()
    val failures = mutableStateMapOf<CoverOffer, StringResource>()
    var running by mutableStateOf(false)
    var paused by mutableStateOf(false)
    var scanFailed by mutableStateOf(false)
    var loading by mutableStateOf(false)

    suspend fun scan() {
        if (running || loading) return
        loading = true
        scanFailed = false
        try {
            val rows = batch.scan()
            offers = rows
            selected = rows.filterTo(mutableSetOf()) { it.issue == null && !it.requiresPermission }
            permissions = emptySet()
            failures.clear()
            done.clear()
            paused = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            scanFailed = true
            offers = emptyList()
            selected = emptySet()
            failures.clear()
            done.clear()
        } finally {
            loading = false
        }
    }

    suspend fun preview(row: CoverOffer) = batch.preview(row, service, language)

    suspend fun applySelection(retry: Boolean = false, only: CoverOffer? = null) {
        if (running || loading) return
        val queue = offers.filter { it in selected && (only == null || it == only) && (!retry || it in failures) }
        running = true
        paused = false
        try {
            for (row in queue) {
                if (paused) break
                currentCoroutineContext().ensureActive()
                try {
                    val image = preview(row)
                    CoverDecoder().decode(image)
                    batch.cache(row, image, permission = row in permissions)
                    done.add(row)
                    selected = selected - row
                    failures.remove(row)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    failures[row] = error.coverMessage()
                    if (error is ProviderBusyException) paused = true
                }
            }
        } finally {
            running = false
        }
    }
}

private fun Exception.coverMessage() = when (this) {
    is CoverChanged -> Res.string.fill_changed
    is ImageCacheDenied -> Res.string.metadata_cache_denied
    is ProviderBusyException -> Res.string.fill_wait
    else -> Res.string.metadata_download_failed
}

@Composable
internal fun CoverBatchReview(batch: CoverBatch, service: MetadataService, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val language = preferredMetadataLanguage()
    val state = remember(batch, service, language) { CoverReview(batch, service, language) }
    LaunchedEffect(state) { state.scan() }
    val idle = !state.running && !state.loading
    val selected = state.selected
    @Composable fun Actions() {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (state.running) {
                SettingsAction(stringResource(Res.string.fill_pause), "coverPause", enabled = !state.paused) {
                    state.paused = true
                }
            } else {
                SettingsAction(stringResource(Res.string.fill_scan), "coverScan", enabled = idle) {
                    scope.launch { state.scan() }
                }
                if (state.failures.keys.any { it in selected }) {
                    SettingsAction(stringResource(Res.string.fill_retry), "coverRetry", enabled = idle) {
                        scope.launch { state.applySelection(retry = true) }
                    }
                }
                SettingsAction(if (state.paused) stringResource(Res.string.fill_resume)
                    else stringResource(Res.string.fill_apply, selected.size), "coverApply",
                    filled = true, enabled = idle && selected.isNotEmpty()) {
                    scope.launch { state.applySelection() }
                }
            }
        }
    }
    GameToolPage({ if (!state.running) close() }, blocked = state.running) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding().testTag("coverReview"),
            color = pageColor()) {
            BoxWithConstraints {
                val sticky = maxWidth >= 720.dp * layoutFontScale && maxHeight >= 480.dp * layoutFontScale
                val inset = if (LocalShellCompact.current) 16.dp else 24.dp
                Column {
                    SettingsDetailHeader(stringResource(Res.string.fill_review_title),
                        stringResource(Res.string.metadata_close), close, Modifier.testTag("coverClose"),
                        enabled = !state.running, action = if (sticky) ({ Actions() }) else null)
                    if (!idle) BusyBar(Modifier.fillMaxWidth())
                    Text(stringResource(Res.string.fill_result, state.done.size, state.failures.size, selected.size),
                        Modifier.padding(horizontal = inset, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(Modifier.widthIn(max = 1024.dp).fillMaxWidth().weight(1f, fill = false).padding(start = inset, end = inset, bottom = inset)
                        .clip(PanelShape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, PanelShape)) {
                        item {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(Gap)) {
                                Text(stringResource(Res.string.fill_help), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (state.scanFailed) Text(stringResource(Res.string.metadata_load_error),
                                    color = MaterialTheme.colorScheme.error)
                                else if (idle && state.offers.isEmpty()) Text(stringResource(Res.string.fill_empty))
                                if (!sticky) Actions()
                            }
                        }
                        items(state.offers, key = { "${it.ref.kind}:${it.ref.id}" }) { row ->
                            key(row) { CoverRow(row, state, idle) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CoverRow(row: CoverOffer, state: CoverReview, idle: Boolean) {
    val complete = row in state.done
    val available = idle && !complete && row.issue == null
    val checked = row in state.selected
    val permitted = row in state.permissions
    val caption = listOfNotNull(row.ref.kind.label(), row.store?.label ?: row.provider?.label).joinToString(" · ")
    val colors = MaterialTheme.colorScheme
    @Composable fun Identity() {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(row.title, style = MaterialTheme.typography.titleMedium)
            if (row.issue == null) Text(caption, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
    val issue = when (row.issue) {
        CoverIssue.Protected -> Res.string.fill_protected
        CoverIssue.NotLinked -> Res.string.fill_not_linked
        CoverIssue.NoImage -> Res.string.fill_missing
        CoverIssue.Expired -> Res.string.metadata_expired
        CoverIssue.Invalid -> Res.string.fill_invalid
        CoverIssue.Unsupported -> Res.string.fill_unsupported
        null -> null
    }
    HorizontalDivider()
    val wide = !LocalShellCompact.current
    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (wide && issue == null) {
            val height = if (row.ref.kind == MediaKind.MUSIC) 44.dp else 64.dp
            MediaArtwork(row.ref, row.title, Modifier.size(44.dp, height).clip(MaterialTheme.shapes.small), automatic = false)
        } else if (wide) {
            StitchIcon(Glyph.Info, Modifier.size(18.dp), colors.onSurfaceVariant)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (issue == null) Gap else 2.dp)) {
            if (issue != null || complete) {
                Identity()
                val page = row.gridPage
                if (page == null) {
                    Text(if (issue == null) stringResource(Res.string.fill_done) else "$caption · " + stringResource(issue),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    val browser = LocalUriHandler.current
                    var failed by remember(page) { mutableStateOf(false) }
                    Text(stringResource(Res.string.fill_grid_rights), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    StitchOutlinedButton({
                        failed = runCatching { browser.openUri(page) }.isFailure
                    }, Modifier.testTag("fillGrid-${row.ref.id}"), enabled = idle) {
                        Text(stringResource(Res.string.metadata_source, ProviderId.STEAMGRIDDB.label))
                    }
                    if (failed) Text(stringResource(Res.string.metadata_browse_failed),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                }
            } else {
                Row(Modifier.fillMaxWidth().testTag("fillCheck-${row.ref.id}")
                    .toggleable(checked, available && (!row.requiresPermission || permitted), Role.Checkbox) {
                        state.selected = if (it) state.selected + row else state.selected - row
                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Gap)) {
                    StitchCheckbox(checked, null, enabled = available && (!row.requiresPermission || permitted))
                    Identity()
                }
                if (row.requiresPermission) Row(Modifier.fillMaxWidth()
                    .toggleable(permitted, available, Role.Checkbox) {
                        state.permissions = if (it) state.permissions + row else state.permissions - row
                        state.selected = if (it) state.selected + row else state.selected - row
                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Gap)) {
                    StitchCheckbox(permitted, null, enabled = available)
                    Text(stringResource(Res.string.metadata_rights), style = MaterialTheme.typography.bodySmall)
                }
                CoverPreview(row, state, available)
                state.failures[row]?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
        }
        if (wide) {
            if (row in state.failures) {
                val scope = rememberCoroutineScope()
                StitchOutlinedButton({ scope.launch { state.applySelection(retry = true, only = row) } },
                    Modifier.testTag("fillRetry-${row.ref.id}"), enabled = checked && available) {
                    Text(stringResource(Res.string.fill_single_retry))
                }
            } else {
                val status = when {
                    complete -> Res.string.fill_done
                    issue != null -> Res.string.fill_skipped
                    row.requiresPermission && !permitted -> Res.string.fill_permission
                    else -> Res.string.fill_ready
                }
                Surface(shape = MaterialTheme.shapes.small, color = colors.surfaceContainerLow) {
                    Text(stringResource(status), Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun CoverPreview(row: CoverOffer, state: CoverReview, available: Boolean) {
    var revision by remember { mutableIntStateOf(0) }
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var problem by remember { mutableStateOf<StringResource?>(null) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(revision) {
        if (revision == 0) return@LaunchedEffect
        loading = true
        problem = null
        image = null
        try {
            val art = state.preview(row)
            val bitmap = checkNotNull(art.thumbnail())
            val remaining = checkNotNull(art.expiresAtMillis) - Clock.System.now().toEpochMilliseconds()
            if (remaining > 0L) {
                image = bitmap
                loading = false
                delay(remaining)
                image = null
            }
            problem = Res.string.metadata_expired
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            problem = failure.coverMessage()
        } finally {
            loading = false
        }
    }
    if (loading) BusyBar(Modifier.fillMaxWidth())
    else if (image == null) StitchTextButton({ revision++ }, enabled = available) {
        Text(stringResource(Res.string.metadata_download))
    }
    image?.let { Image(it, row.title, Modifier.size(144.dp)) }
    problem?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
}

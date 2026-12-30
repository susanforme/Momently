package app.momently

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ScreenScore(info: ScreenInfo) {
    val score = info.scoreTenths
    val label = if (score == null || info.votes <= 0) stringResource(Res.string.tmdb_none)
        else stringResource(Res.string.tmdb_rating, (score / 10.0).toString(), info.votes.toString())
    Text(label, Modifier.testTag("tmdbScore"), color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge)
}

@Composable
internal fun ScreenSummary(item: MetadataCandidate) {
    val info = item.screen ?: return
    val tv = item.sourceUrl.startsWith("https://www.themoviedb.org/tv/")
    val caption = listOf(info.original.takeUnless { it == item.title }.orEmpty(), info.date)
        .filter(String::isNotBlank).joinToString(" · ")
    if (caption.isNotEmpty()) Text(caption, style = MaterialTheme.typography.bodyMedium)
    ScreenScore(info)
    val facts = listOfNotNull(
        info.minutes?.let {
            val duration = mediaDuration(it.toLong(), DurationStyle.Exact)
            if (tv) stringResource(Res.string.tmdb_episode_time, duration) else duration
        },
        info.seasons?.let { stringResource(Res.string.tmdb_seasons, it.toString()) },
        info.episodes?.let { stringResource(Res.string.tmdb_episodes, it.toString()) },
        info.genres, info.countries, info.language.uppercase(),
    ).filter(String::isNotBlank).joinToString(" · ")
    if (facts.isNotBlank()) Text(facts, style = MaterialTheme.typography.bodySmall)
    if (info.creators.isNotBlank()) Text(
        stringResource(if (tv) Res.string.tmdb_creators else Res.string.movie_directors) + "  " + info.creators,
        style = MaterialTheme.typography.bodyMedium)
    if (info.cast.isNotBlank()) Text(stringResource(Res.string.tmdb_people) + "  " + info.cast,
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun TmdbRecord(ref: MediaRef) { key(ref) { TmdbRecordContent(ref) } }

@Composable
private fun TmdbRecordContent(ref: MediaRef) {
    val sources = LocalSources.current
    val store = sources.store
    val links by remember(store, ref) { store.links(ref).catch { emit(emptyList()) } }.collectAsState(emptyList())
    val item = links.firstOrNull { it.provider == ProviderId.TMDB } ?: return
    val enabled = !LocalSearchPreview.current && ProviderId.TMDB in LocalAppearance.current?.data?.get(ref.kind).orEmpty()
    val posters = enabled && LocalAppearance.current?.data?.autoCovers == true
    val language = preferredMetadataLanguage()
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    var posterFailed by remember(item.externalId, item.imageUrl) { mutableStateOf(false) }
    var posterRetry by remember(item.externalId) { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var lastRefresh by remember(item.externalId) { mutableStateOf<MetadataCandidate?>(null) }
    var expanded by remember { mutableStateOf(false) }

    var pending by remember(item) { mutableStateOf<MetadataCandidate?>(null) }

    suspend fun load(refresh: Boolean, accepted: MetadataCandidate? = null) {
        if (busy) return
        busy = true
        failed = false
        try {
            if (refresh || item.screen?.complete != true) {
                val locale = if (language.startsWith("zh", true)) "zh-CN" else "en-US"
                val fresh = accepted ?: sources.service.tmdbDetails(ref.kind, item.copy(language = locale))
                check(item in store.links(ref).first())
                check(fresh.provider == item.provider && fresh.externalId == item.externalId)
                if (refresh && accepted == null) {
                    pending = fresh
                    return
                }
                store.link(ref, fresh)
                if (refresh) {
                    lastRefresh = item
                    if (posterFailed && fresh.imageUrl == item.imageUrl) posterRetry++
                }
            }
        } catch (c: CancellationException) { throw c }
        catch (_: Exception) { failed = true }
        finally { busy = false }
    }

    pending?.let { fresh ->
        EntryDialog(stringResource(Res.string.tmdb_preview_update), dirty = false, valid = !busy,
            onDismiss = { pending = null },
            onSave = {
                load(true, accepted = fresh)
                check(!failed)
                pending = null
            }, saveTag = "tmdbApply") {
            Text(stringResource(Res.string.tmdb_keep_local), style = MaterialTheme.typography.bodySmall)
            for ((label, record) in listOf(Res.string.tmdb_previous to item, Res.string.tmdb_candidate to fresh)) {
                Text(stringResource(label), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary)
                Text(record.title.ifBlank { record.screen?.original.orEmpty() })
                ScreenSummary(record)
                if (record.description.isNotBlank()) Text(record.description, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    // A slow or unavailable credits endpoint must not prevent loading a confirmed poster.
    LaunchedEffect(item.externalId, enabled) { if (enabled && item.screen?.complete != true) load(false) }
    LaunchedEffect(item.externalId, item.imageUrl, posters, posterRetry) {
        posterFailed = false
        if (posters && item.imageUrl != null) {
            try {
                sources.loadCover(ref, setOf(ProviderId.TMDB))
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                posterFailed = true
            }
        }
    }
    Column(Modifier.fillMaxWidth().testTag("tmdbRecord").padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ref.kind == MediaKind.MOVIE) MediaArtwork(ref, item.title,
                Modifier.width(88.dp).aspectRatio(.67f).clip(PanelShape))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) { ScreenSummary(item) }
        }
        if (item.description.isNotBlank()) Text(item.description, Modifier.clickable { expanded = !expanded },
            maxLines = if (expanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium)
        TmdbCatalog(ref.kind, item)
        lastRefresh?.let { TmdbChangeSummary(it, item) }
        if (failed || posterFailed) Text(stringResource(Res.string.tmdb_retry), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        if (busy) BusyBar(Modifier.fillMaxWidth())
        if (!LocalSearchPreview.current) StitchTextButton({ scope.launch { load(true) } }, Modifier.testTag("tmdbRefresh"), enabled = !busy) {
            Text(stringResource(Res.string.tmdb_refresh))
        }
    }
}

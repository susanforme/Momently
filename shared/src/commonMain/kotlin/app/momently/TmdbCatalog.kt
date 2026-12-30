package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun TmdbChangeSummary(before: MetadataCandidate, after: MetadataCandidate) {
    val from = before.screen
    val to = after.screen
    val changes = listOfNotNull(
        Res.string.tmdb_also.takeIf { from?.aliases != to?.aliases },
        Res.string.tmdb_season_list.takeIf { from?.seasonIndex != to?.seasonIndex },
        Res.string.metadata_cover.takeIf { before.imageUrl != after.imageUrl },
        Res.string.tmdb_details_group.takeIf {
            before.title != after.title || before.description != after.description ||
                from?.copy(aliases = emptyList(), seasonIndex = emptyList()) !=
                to?.copy(aliases = emptyList(), seasonIndex = emptyList())
        },
    ).map { stringResource(it) }
    Text(if (changes.isEmpty()) stringResource(Res.string.tmdb_unchanged)
        else stringResource(Res.string.tmdb_change_summary, changes.joinToString(" · ")),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun TmdbCatalog(kind: MediaKind, item: MetadataCandidate) {
    key(kind, item) { CatalogContent(kind, item) }
}

@Composable
private fun CatalogContent(kind: MediaKind, item: MetadataCandidate) {
    val info = item.screen ?: return
    val service = LocalSources.current.service
    var gallery by remember { mutableStateOf(false) }
    var seasons by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ScreenSeason?>(null) }
    val ids = listOfNotNull("TMDB " + item.externalId, info.imdb.takeIf { it.isNotEmpty() }?.let { "IMDb $it" },
        info.tvdb.takeIf { it.isNotEmpty() }?.let { "TVDB $it" })
    Text(ids.joinToString(" · "), style = MaterialTheme.typography.labelMedium)
    if (info.aliases.isNotEmpty()) {
        var more by remember { mutableStateOf(false) }
        StitchTextButton({ more = !more }, Modifier.testTag("tmdbAliases")) {
            Text(stringResource(Res.string.tmdb_also) + " · " + info.aliases.joinToString(" / "),
                maxLines = if (more) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
        }
    }
    FlowRow {
        StitchTextButton({ gallery = true }, Modifier.testTag("tmdbGallery")) { Text(stringResource(Res.string.tmdb_gallery)) }
        if (info.seasonIndex.isNotEmpty()) {
            StitchTextButton({ seasons = true }, Modifier.testTag("tmdbSeasons")) { Text(stringResource(Res.string.tmdb_season_list)) }
        }
    }
    if (!gallery && !seasons) return
    fun close() { gallery = false; seasons = false; selected = null }
    val season = selected
    StitchAlertDialog(
        scrollBody = false,
        onDismissRequest = { if (season != null) selected = null else close() },
        title = { Text(when {
            season != null -> stringResource(Res.string.tmdb_season_name, season.number)
            gallery -> stringResource(Res.string.tmdb_gallery)
            else -> stringResource(Res.string.tmdb_season_list)
        }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
                Text(stringResource(Res.string.tmdb_readonly), style = MaterialTheme.typography.bodySmall)
                val list = Modifier.fillMaxWidth().heightIn(max = 420.dp)
                when {
                    gallery -> RemoteResult({ service.tmdbImages(kind, item) }) { images ->
                        var shown by remember { mutableStateOf<ScreenImage?>(null) }
                        LazyColumn(list) {
                            if (images.isEmpty()) item { Text(stringResource(Res.string.tmdb_no_items)) }
                            items(images, key = { it.role.name + it.url }) { image ->
                                ImageChoice(image, shown == image) { shown = if (shown == image) null else image }
                            }
                        }
                    }
                    season != null -> RemoteResult({ service.tmdbSeason(item, season) }) { data ->
                        var shown by remember { mutableStateOf<ScreenImage?>(null) }
                        LazyColumn(list, verticalArrangement = Arrangement.spacedBy(Gap)) {
                            if (data.overview.isNotBlank()) item { Text(data.overview) }
                            if (data.skipped > 0) item { Text(stringResource(Res.string.tmdb_unmapped, data.skipped)) }
                            if (data.episodes.isEmpty()) item { Text(stringResource(Res.string.tmdb_no_items)) }
                            items(data.episodes, key = { it.externalId }) { episode ->
                                EpisodeSummary(season.number, episode)
                                episode.still?.let { image ->
                                    ImageChoice(image, shown == image) { shown = if (shown == image) null else image }
                                }
                            }
                        }
                    }
                    else -> LazyColumn(list) {
                        items(info.seasonIndex, key = { it.externalId }) { row ->
                            StitchTextButton({ selected = row }, Modifier.fillMaxWidth().testTag("tmdbSeason-" + row.number)) {
                                Text(listOfNotNull(row.title.ifBlank { stringResource(Res.string.tmdb_season_name, row.number) },
                                    row.episodes?.let { stringResource(Res.string.tmdb_episodes, it.toString()) })
                                    .joinToString(" · "))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { StitchTextButton({ close() }, Modifier.testTag("tmdbCloseCatalog")) { Text(stringResource(Res.string.metadata_close)) } },
        dismissButton = {
            if (season != null) StitchTextButton({ selected = null }) { Text(stringResource(Res.string.tmdb_season_list)) }
        },
    )
}

@Composable
private fun EpisodeSummary(season: Int, episode: ScreenEpisode) {
    val label = if (season == 0) stringResource(Res.string.series_special_label, episode.number)
        else stringResource(Res.string.series_label, season, episode.number)
    Text(listOf(label, episode.title).filter(String::isNotBlank).joinToString(" · "), Modifier.testTag("tmdbEpisode-" + episode.externalId), style = MaterialTheme.typography.titleSmall)
    Text(listOfNotNull("TMDB " + episode.externalId, episode.airedOn?.toString(),
        episode.minutes?.let { mediaDuration(it.toLong(), DurationStyle.Exact) }).joinToString(" · "),
        style = MaterialTheme.typography.labelMedium)
    if (episode.directors.isNotEmpty()) Text(stringResource(Res.string.movie_directors) + " · " + episode.directors)
    if (episode.guests.isNotEmpty()) Text(stringResource(Res.string.tmdb_people) + " · " + episode.guests)
    if (episode.overview.isNotEmpty()) Text(episode.overview, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ImageChoice(image: ScreenImage, selected: Boolean, choose: () -> Unit) {
    val service = LocalSources.current.service
    val label = stringResource(when (image.role) {
        ArtworkRole.BACKDROP -> Res.string.tmdb_backdrop
        ArtworkRole.LOGO -> Res.string.tmdb_logo_name
        ArtworkRole.SCREENSHOT -> Res.string.tmdb_still
        else -> Res.string.metadata_cover
    })
    val language = if (image.language == "und") stringResource(Res.string.tmdb_no_language) else image.language
    val text = listOfNotNull(label, language, image.width?.let { it.toString() + " × " + image.height }).joinToString(" · ")
    StitchTextButton(choose, Modifier.fillMaxWidth().testTag("tmdbImage-" + image.role)) { Text(text) }
    if (selected) RemoteResult({ service.tmdbPreview(image) }) {
        CoverImage(it, text, Modifier.fillMaxWidth().height(180.dp).testTag("tmdbImagePreview"))
    }
}

@Composable
private fun <T : Any> RemoteResult(load: suspend () -> T, content: @Composable (T) -> Unit) {
    var value by remember { mutableStateOf<T?>(null) }
    var failure by remember { mutableStateOf<Exception?>(null) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(attempt) {
        try { value = load() }
        catch (c: CancellationException) { throw c }
        catch (e: Exception) { failure = e }
    }
    val current = value
    when {
        current != null -> content(current)
        failure != null -> {
            Text(stringResource(when (failure) {
                is ProviderAccessException -> Res.string.tmdb_setup
                is ProviderBusyException -> Res.string.metadata_busy
                else -> Res.string.tmdb_error
            }), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            StitchTextButton({ failure = null; attempt++ }) { Text(stringResource(Res.string.library_retry)) }
        }
        else -> BusyBar(Modifier.fillMaxWidth())
    }
}

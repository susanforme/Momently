package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.data.providers.GameCatalogClient
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal data class StoreSuggestion(val game: Game, val candidate: CatalogGame) {
    val changes = candidate.missingIn(game.details)
}

internal suspend fun storeSuggestions(
    games: List<Game>, ids: List<String>, progress: (Int) -> Unit, lookup: suspend (MetadataCandidate) -> CatalogGame?,
): List<StoreSuggestion> {
    val byId = games.associateBy { it.id }
    return ids.distinct().mapIndexedNotNull { index, id ->
        progress(index + 1)
        val game = byId[id] ?: return@mapIndexedNotNull null
        val appId = game.holdings.map { it.item }.filter { it.store == GameStore.STEAM }
            .map { it.externalId }.distinct().singleOrNull() ?: return@mapIndexedNotNull null
        val page = GamePage.Steam.resolve(appId) ?: return@mapIndexedNotNull null
        val choice = lookup(page)?.takeIf { it.matchedPage == page } ?: return@mapIndexedNotNull null
        StoreSuggestion(game, choice).takeIf { it.changes.isNotEmpty() }
    }
}

@Composable
internal fun ColumnScope.StoreEnrichment(library: GameLibrary, ids: List<String>, saving: (Boolean) -> Unit) {
    val store = library.catalog ?: return
    val pages = remember(ids) { ids.distinct().chunked(20) }
    var page by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val language = preferredMetadataLanguage()
    var progress by remember { mutableIntStateOf(0) }
    var writing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    var rows by remember { mutableStateOf<List<StoreSuggestion>?>(null) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var saved by remember { mutableIntStateOf(0) }
    var rejected by remember { mutableIntStateOf(0) }
    if (saved + rejected > 0) Text(stringResource(Res.string.store_enriched, saved, rejected),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    val batch = pages.getOrNull(page) ?: return
    val suggestions = rows
    fun advance() { page++; rows = null; chosen = emptySet() }
    error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
    if (suggestions == null) {
        Text(stringResource(Res.string.store_lookup_help), style = MaterialTheme.typography.bodySmall)
        if (progress != 0) {
            BusyBar(Modifier.fillMaxWidth())
            Text("Wikidata · $progress / ${batch.size}")
        } else StitchOutlinedButton({
            progress = 1
            error = null
            scope.launch {
                val client = GameCatalogClient()
                try {
                    val pending = storeSuggestions(library.games.first(), batch, { progress = it }) { link ->
                        val match = client.search(GameCatalog.WIKI, link.externalId, "", page = link, language = language)
                            .singleOrNull()
                        match?.let { client.wikiDetails(it, language) }
                    }
                    rows = pending
                    chosen = pending.mapTo(mutableSetOf()) { it.game.id }
                } catch (e: CancellationException) { throw e }
                catch (_: ProviderBusyException) { error = Res.string.metadata_busy }
                catch (_: Exception) { error = Res.string.metadata_search_failed }
                finally { client.close(); progress = 0 }
            }
        }, Modifier.testTag("storeLookup")) {
            Text(stringResource(Res.string.store_lookup, page + 1, pages.size))
        }
        if (error != null) StitchTextButton(::advance) { Text(stringResource(Res.string.store_skip_page)) }
        return
    }
    Text(stringResource(Res.string.store_found, suggestions.size, batch.size), style = MaterialTheme.typography.labelLarge)
    if (suggestions.isNotEmpty()) LazyColumn(Modifier.weight(1f, false)) {
        items(suggestions, key = { it.game.id }) { row ->
            val id = row.game.id
            Row(Modifier.fillMaxWidth().toggleable(id in chosen, !writing, Role.Checkbox) {
                chosen = if (it) chosen + id else chosen - id
            }.heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                StitchCheckbox(id in chosen, null, enabled = !writing)
                Column(Modifier.weight(1f)) {
                    Text(row.game.details.displayTitle + " · " + row.candidate.title + " · Q" + row.candidate.identity.id)
                    for ((field, value) in row.changes) {
                        Text(stringResource(field.label) + " · " + value, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Gap)) {
        StitchTextButton(::advance, enabled = !writing) { Text(stringResource(Res.string.store_skip_page)) }
        if (suggestions.isNotEmpty()) StitchButton({
            saving(true)
            writing = true
            scope.launch {
                try {
                    for ((game, candidate) in suggestions.filter { it.game.id in chosen }) {
                        try {
                            store.fill(game, candidate, candidate.missingIn(game.details).keys)
                            saved++
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { rejected++ }
                    }
                    advance()
                } finally { writing = false; saving(false) }
            }
        }, enabled = !writing && chosen.isNotEmpty()) {
            Text(stringResource(Res.string.store_confirm, chosen.size))
        }
    }
}

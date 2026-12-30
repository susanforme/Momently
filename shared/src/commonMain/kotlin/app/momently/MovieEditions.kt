package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun EditionChoice(movie: Movie, selected: String?, enabled: Boolean, choose: (String?) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected == null, { choose(null) }, { Text(stringResource(Res.string.edition_none)) }, enabled = enabled)
        for (edition in movie.editions) {
            FilterChip(selected == edition.id, { choose(edition.id) }, { Text(edition.details.name) },
                enabled = enabled, modifier = Modifier.testTag("chooseEdition-" + edition.id))
        }
    }
}

@Composable
internal fun WatchEdition(movie: Movie, watch: Watch, enabled: Boolean, select: (String?) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        TextButton({ menu = true }, enabled = enabled, modifier = Modifier.testTag("watchEdition-" + watch.id)) {
            Text(movie.editions.find { it.id == watch.editionId }?.details?.name ?: stringResource(Res.string.edition_none))
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text(stringResource(Res.string.edition_none)) }, { menu = false; select(null) })
            movie.editions.forEach { cut ->
                DropdownMenuItem({ Text(cut.details.name) }, { menu = false; select(cut.id) })
            }
        }
    }
}

@Composable
internal fun MovieEditions(movie: Movie, library: MovieLibrary) = key(movie.id) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MovieEdition?>(null) }
    MovieDetailRow(stringResource(Res.string.film_editions), movie.editions.size.toString(),
        "movieEditions", expanded) { expanded = !expanded }
    if (expanded) {
        Text(stringResource(Res.string.edition_shared), style = MaterialTheme.typography.bodySmall)
        for (cut in movie.editions) key(cut.id) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(cut.details.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                    val count = movie.watches.count { it.editionId == cut.id }
                    Text(listOfNotNull(
                        cut.details.runtimeMinutes?.let { stringResource(Res.string.tmdb_minutes, it.toString()) },
                        stringResource(Res.string.film_watch_count, count),
                    ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
                TextButton({ editing = cut }, Modifier.testTag("editEdition-" + cut.id)) {
                    Text(stringResource(Res.string.edit_label))
                }
            }
            MovieResume(cut.positionTicks, true, { library.setEditionPosition(movie.id, cut.id, it) }, "resume-" + cut.id)
            HorizontalDivider()
        }
        TextButton({ adding = true }, Modifier.testTag("addEdition")) { Text(stringResource(Res.string.edition_add)) }
    }
    if (adding || editing != null) {
        EditionDialog(movie, library, editing) { adding = false; editing = null }
    }
}

@Composable
internal fun EditionDialog(movie: Movie, library: MovieLibrary, expected: MovieEdition?, dismiss: () -> Unit) {
    val old = expected?.details
    var name by rememberSaveable { mutableStateOf(old?.name.orEmpty()) }
    var length by rememberSaveable { mutableStateOf(old?.runtimeMinutes?.toString().orEmpty()) }
    var file by rememberSaveable { mutableStateOf(old?.fileRef.orEmpty()) }
    var server by remember { mutableStateOf(old?.binding) }
    val minutes = length.toIntOrNull()
    val draft = if (name.isBlank() || length.isNotEmpty() && minutes == null) null else try {
        EditionDraft(name.trim(), minutes, file.trim().ifEmpty { null }, server)
    } catch (_: IllegalArgumentException) { null }
    val valid = draft != null && movie.editions.none { it.id != expected?.id && it.details.name.equals(draft.name, true) }
    val dirty = name != old?.name.orEmpty() || length != old?.runtimeMinutes?.toString().orEmpty() ||
        file != old?.fileRef.orEmpty() || server != old?.binding
    val store = LocalSources.current.store
    val links by remember(store, movie.id) {
        store.links(MediaRef(MediaKind.MOVIE, movie.id)).catch { emit(emptyList()) }
    }.collectAsState(emptyList())
    val tmdb = links.firstOrNull { it.provider == ProviderId.TMDB }?.screen?.minutes
    EntryDialog(stringResource(if (old == null) Res.string.edition_add else Res.string.film_editions),
        dirty, valid && dirty, dismiss, { library.saveEdition(movie.id, expected, checkNotNull(draft)) },
        saveTag = "saveEdition") {
        Text(movie.title, style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().testTag("editionName"),
            singleLine = true, label = { Text(stringResource(Res.string.edition_name)) })
        OutlinedTextField(length, { length = it }, Modifier.fillMaxWidth().testTag("editionLength"),
            singleLine = true, label = { Text(stringResource(Res.string.edition_length)) })
        if (tmdb != null && tmdb != minutes) {
            SuggestionChip({ length = tmdb.toString() }, {
                Text("TMDB · " + stringResource(Res.string.tmdb_minutes, tmdb.toString()))
            })
        }
        OutlinedTextField(file, { file = it }, Modifier.fillMaxWidth().testTag("editionFile"),
            singleLine = true, label = { Text(stringResource(Res.string.edition_file)) })
        EditionServers(movie, expected, server) { server = it }
        if (dirty && !valid) Text(stringResource(Res.string.edition_invalid), color = MaterialTheme.colorScheme.error)
        if (dirty && valid && old != null) {
            Text(listOfNotNull(old.name, old.runtimeMinutes, old.fileRef).joinToString(" · ") + " → " +
                listOfNotNull(name.trim(), minutes, file.takeIf { it.isNotBlank() }).joinToString(" · "))
        }
    }
}

@Composable
private fun EditionServers(movie: Movie, expected: MovieEdition?, selected: EditionBinding?, set: (EditionBinding?) -> Unit) {
    val store = LocalMovieSources.current ?: return
    var failed by remember { mutableStateOf(false) }
    val choices by remember(store, movie.id) {
        combine(store.profiles, store.movieSources(movie.id)) { profiles, bindings ->
            bindings.filterNot { it.conflict }.mapNotNull { row ->
                val profile = profiles.find { it.id == row.profileId } ?: return@mapNotNull null
                EditionBinding(row.profileId, row.remoteId) to (profile.name + " · " + row.remoteTitle)
            }
        }.catch { failed = true }
    }.collectAsState(emptyList())
    if (failed || selected != null && choices.none { it.first == selected }) Text(stringResource(Res.string.sources_failed))
    if (choices.isEmpty() && selected == null) return
    Text(stringResource(Res.string.edition_server))
    FilterChip(selected == null, { set(null) }, { Text(stringResource(Res.string.edition_unbind)) })
    for ((binding, label) in choices) {
        FilterChip(selected == binding, { set(binding) }, { Text(label) },
            enabled = movie.editions.none { it.id != expected?.id && it.details.binding == binding })
    }
}

package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.momently.media.VaultChange
import app.momently.media.VaultConflict
import app.momently.media.VaultReview
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun VaultChanges(
    review: VaultReview, idle: Boolean, skip: () -> Unit, apply: (String, Set<String>) -> Unit,
) {
    val choices = remember(review) { mutableStateMapOf<String, Boolean>() }
    val changes = stringResource(Res.string.vault_counts, review.remoteChanges, review.localChanges)
    Text(changes, Modifier.testTag("vaultCounts"))
    if (review.changes.isNotEmpty()) {
        val (incoming, outgoing) = remember(review) { review.changes.partition { it.incoming } }
        if (incoming.isNotEmpty()) ChangeList(incoming, true)
        if (outgoing.isNotEmpty()) ChangeList(outgoing, false)
    } else if (review.remoteChanges == 0 && review.localChanges == 0 && review.conflicts.isEmpty()) {
        Text(stringResource(Res.string.vault_no_changes))
    }
    val conflicts = review.conflicts
    ConflictChoices(conflicts, choices, idle)
    val resolved = choices.size == conflicts.size
    val remote = choices.filterValues { it }.keys.toSet()
    val description = changes + "\n" + stringResource(Res.string.vault_sync_warning, remote.size)
    Text(stringResource(Res.string.vault_review_info))
    StitchButton({ apply(description, remote) }, Modifier.testTag("vaultApply"), enabled = idle && resolved) {
        Text(stringResource(Res.string.vault_sync_apply))
    }
    StitchTextButton(skip, Modifier.testTag("vaultSkip"), enabled = idle) { Text(stringResource(Res.string.vault_skip)) }
}

@Composable
internal fun ConflictChoices(
    conflicts: List<VaultConflict>, choices: MutableMap<String, Boolean>, idle: Boolean, file: Boolean = false,
) {
    if (conflicts.isNotEmpty()) {
        Text(stringResource(Res.string.vault_conflicts, choices.size, conflicts.size),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp).testTag("vaultConflicts"),
            verticalArrangement = Arrangement.spacedBy(Gap)) {
            itemsIndexed(conflicts, key = { _, item -> item.key }) { index, conflict ->
                SettingsPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Gap).selectableGroup()) {
                        val caption = conflict.title + " · " + vaultFieldLabel(conflict.field)
                        Text(caption, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                        for (remote in listOf(false, true)) {
                            val selected = choices[conflict.key] == remote
                            val label = stringResource(when {
                                !remote -> Res.string.vault_mine
                                file -> Res.string.file_merge_use_file
                                else -> Res.string.vault_theirs
                            })
                            val value = vaultFieldValue(conflict.field, if (remote) conflict.remote else conflict.local)
                            val tag = if (remote) "vaultRemote-" else "vaultLocal-"
                            Row(Modifier.fillMaxWidth().testTag(tag + index)
                                .selectable(selected, role = Role.RadioButton, enabled = idle) { choices[conflict.key] = remote }
                                .heightIn(min = 48.dp).padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(Gap),
                                verticalAlignment = Alignment.CenterVertically) {
                                StitchRadioButton(selected, null, enabled = idle)
                                Column(Modifier.weight(1f)) {
                                    Text(label, style = MaterialTheme.typography.labelLarge)
                                    Text(value)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChangeList(changes: List<VaultChange>, incoming: Boolean, file: Boolean = false) {
    val title = stringResource(when {
        file -> Res.string.file_merge_incoming
        incoming -> Res.string.vault_incoming
        else -> Res.string.vault_outgoing
    })
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    val here = stringResource(Res.string.vault_here)
    val there = stringResource(if (file) Res.string.file_merge_file else Res.string.vault_there)
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)
        .testTag(if (incoming) "vaultIncoming" else "vaultOutgoing"),
        verticalArrangement = Arrangement.spacedBy(Gap)) {
        itemsIndexed(changes) { _, item ->
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.title + " · " + vaultFieldLabel(item.field), style = MaterialTheme.typography.titleSmall)
                val local = here + " · " + vaultFieldValue(item.field, item.local)
                val remote = there + " · " + vaultFieldValue(item.field, item.remote)
                Text(if (incoming) local else remote, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (incoming) remote else local)
                HorizontalDivider()
            }
        }
    }
}

@Composable
internal fun vaultFieldValue(field: String, value: String?): String = when {
    field == "trash" || field == "trashedAt" -> value?.toLongOrNull()?.let {
        stringResource(Res.string.vault_trashed_at, vaultDate(it))
    } ?: stringResource(Res.string.vault_not_trashed)
    value == null -> stringResource(Res.string.vault_removed)
    value.isEmpty() -> stringResource(Res.string.vault_empty_value)
    (field == "favorite" || field == "seenWithoutHistory") && value in listOf("1", "0") ->
        stringResource(if (value == "1") Res.string.vault_yes else Res.string.vault_no)
    field == "progressMinutes" || field == "runtimeMinutes" || field == "minutes" || field == "priorMinutes" ->
        value.toLongOrNull()?.let { mediaDuration(it, DurationStyle.Exact) } ?: value
    field == "positionTicks" -> value.toLongOrNull()?.let { comparisonTime(it) } ?: value
    else -> value
}

@Composable
internal fun vaultFieldLabel(name: String): String {
    val label = when (name) {
        "originalImage" -> Res.string.originals_label
        "rating" -> Res.string.film_score
        "title" -> Res.string.film_title
        "customTitle" -> Res.string.game_custom_title
        "favorite" -> Res.string.favorite_label
        "note", "notes" -> Res.string.vault_note
        "review" -> Res.string.movie_review
        "movies" -> Res.string.category_movie
        "movieDetails" -> Res.string.vault_film_info
        "movieWatches", "episodeWatches" -> Res.string.history_label
        "games" -> Res.string.category_game
        "sessions" -> Res.string.game_history
        "relations" -> Res.string.vault_game_relation
        "series" -> Res.string.category_series
        "seasons" -> Res.string.series_season
        "episodes" -> Res.string.series_number
        "episodeDetails", "episodeSources" -> Res.string.vault_series_info
        "seasonDetails", "expectedEpisodes" -> Res.string.season_expected
        "airedOn" -> Res.string.vault_air_date
        "artists", "artistId", "artistProfiles", "name" -> Res.string.music_artists
        "aliases" -> Res.string.vault_artist_aliases
        "avatar" -> Res.string.vault_artist_avatar
        "bio" -> Res.string.vault_artist_bio
        "source" -> Res.string.vault_artist_source
        "albums", "albumId", "albumProfiles" -> Res.string.music_albums
        "albumListens" -> Res.string.vault_album_listens
        "songs" -> Res.string.music_songs
        "tracks", "position" -> Res.string.vault_track
        "disc" -> Res.string.vault_disc
        "releases" -> Res.string.release_title
        "musicDetails" -> Res.string.vault_song_info
        "credits" -> Res.string.music_guests
        "listens" -> Res.string.music_history
        "workIdentities", "externalId" -> Res.string.file_merge_external
        "workAliases", "identity" -> Res.string.file_merge_identity
        "gameAliases" -> Res.string.vault_game_alias
        "steamApps" -> Res.string.vault_steam_app
        "holdings" -> Res.string.vault_store_totals
        "origins" -> Res.string.vault_fact_origin
        "episodeMappings" -> Res.string.vault_episode_mapping
        "movieEditions", "editionId" -> Res.string.vault_movie_cut
        "runtimeMinutes" -> Res.string.vault_movie_runtime
        "tags" -> Res.string.manage_tag
        "year" -> Res.string.film_year
        "originalTitle" -> Res.string.movie_original_title
        "premiereDate" -> Res.string.movie_premiere
        "directors" -> Res.string.movie_directors
        "cast" -> Res.string.movie_cast
        "genres" -> Res.string.movie_genres
        "synopsis" -> Res.string.movie_synopsis
        "genre" -> Res.string.music_genre
        "platform" -> Res.string.vault_platform
        "edition" -> Res.string.vault_edition
        "priorMinutes" -> Res.string.vault_prior
        "developer" -> Res.string.game_developer
        "publisher" -> Res.string.game_publisher
        "releaseDate" -> Res.string.game_release
        "startedOn" -> Res.string.game_started
        "completedOn" -> Res.string.game_completed
        "number" -> Res.string.vault_number
        "status" -> Res.string.vault_field_status
        "positionTicks", "progressMinutes" -> Res.string.vault_progress
        "seenWithoutHistory" -> Res.string.vault_seen
        "date" -> Res.string.vault_date
        "minutes" -> Res.string.vault_minutes
        "trash", "trashedAt" -> Res.string.manage_trash
        "value" -> Res.string.vault_field
        else -> return stringResource(Res.string.vault_relation, name)
    }
    return stringResource(label)
}

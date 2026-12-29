package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.momently.media.SeriesEntry
import app.momently.media.SeriesLibrary
import app.momently.resources.*
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SeasonInfoDialog(
    library: SeriesLibrary, entry: SeriesEntry, initialSeason: Int, dismiss: () -> Unit, saved: (Int) -> Unit,
) {
    var season by rememberSaveable { mutableStateOf(initialSeason.toString()) }
    val number = season.toIntOrNull()?.takeIf { it >= 0 }
    val existing = entry.seasons.firstOrNull { it.number == number }
    val original = existing?.expectedEpisodes?.toString().orEmpty()
    var total by rememberSaveable(number) { mutableStateOf(original) }
    val estimate = total.trim().toIntOrNull()
    val valid = total.isBlank() || estimate != null && estimate >= maxOf(1, existing?.episodes?.size ?: 0)
    val dirty = total != original
    EntryDialog(
        title = stringResource(Res.string.season_details),
        dirty = dirty,
        valid = number != null && valid && estimate != existing?.expectedEpisodes,
        onDismiss = dismiss,
        onSave = {
            val target = checkNotNull(number)
            library.saveSeasonDetails(entry.id, target, estimate)
            saved(target)
        },
    ) {
        Text(entry.details.title, style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(season, { season = it }, Modifier.fillMaxWidth().testTag("seasonNumber"),
            enabled = !dirty, singleLine = true, isError = number == null,
            label = { Text(stringResource(Res.string.series_season)) },
            supportingText = { Text(stringResource(Res.string.series_special)) })
        OutlinedTextField(total, { total = it }, Modifier.fillMaxWidth().testTag("seasonExpected"),
            enabled = number != null, singleLine = true, isError = !valid,
            label = { Text(stringResource(Res.string.season_expected)) },
            supportingText = { Text(stringResource(if (valid) Res.string.season_total_help else Res.string.season_bad_total)) })
    }
}

@Composable
internal fun EpisodeInfoDialog(
    library: SeriesLibrary, entry: SeriesEntry, initialSeason: Int, initialEpisode: Int,
    creating: Boolean, dismiss: () -> Unit, saved: (Int) -> Unit,
) {
    var season by rememberSaveable { mutableStateOf(initialSeason.toString()) }
    var episode by rememberSaveable { mutableStateOf(initialEpisode.toString()) }
    val section = season.toIntOrNull()?.takeIf { it >= 0 }
    val number = episode.toIntOrNull()?.takeIf { it > 0 }
    val existing = entry.seasons.firstOrNull { it.number == section }?.episodes?.firstOrNull { it.number == number }
    val original = existing.takeUnless { creating }
    var title by rememberSaveable { mutableStateOf(original?.title.orEmpty()) }
    var date by rememberSaveable { mutableStateOf(original?.airedOn?.toString().orEmpty()) }
    val airedOn = runCatching { LocalDate.parse(date.trim()) }.getOrNull()?.takeIf { it.year in 1..9999 }
    val validDate = date.isBlank() || airedOn != null
    val dirty = title != original?.title.orEmpty() || date != original?.airedOn?.toString().orEmpty()
    val validTarget = section != null && number != null && (existing == null) == creating
    EntryDialog(
        title = stringResource(if (creating) Res.string.episode_new else Res.string.episode_edit),
        dirty = dirty,
        valid = validTarget && validDate && dirty && (!creating || title.isNotBlank() || airedOn != null),
        onDismiss = dismiss,
        onSave = {
            val target = checkNotNull(section)
            library.saveEpisodeDetails(entry.id, target, checkNotNull(number), title, airedOn)
            saved(target)
        },
    ) {
        Text(entry.details.title, style = MaterialTheme.typography.titleMedium)
        if (creating) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(season, { season = it }, Modifier.weight(1f).testTag("episodeSeason"),
                    singleLine = true, isError = section == null,
                    label = { Text(stringResource(Res.string.series_season)) })
                OutlinedTextField(episode, { episode = it }, Modifier.weight(1f).testTag("episodeNumber"),
                    singleLine = true, isError = number == null || existing != null,
                    label = { Text(stringResource(Res.string.series_number)) })
            }
            Text(stringResource(when {
                existing != null -> Res.string.episode_taken
                !validTarget -> Res.string.series_bad_number
                else -> Res.string.episode_no_log
            }), style = MaterialTheme.typography.bodySmall)
        } else {
            Text(if (initialSeason == 0) stringResource(Res.string.series_special_label, initialEpisode)
                else stringResource(Res.string.series_label, initialSeason, initialEpisode))
        }
        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth().testTag("episodeTitle"),
            singleLine = true, label = { Text(stringResource(Res.string.episode_title)) })
        OutlinedTextField(date, { date = it }, Modifier.fillMaxWidth().testTag("episodeAiredOn"),
            singleLine = true, isError = !validDate, label = { Text(stringResource(Res.string.episode_air)) })
        if (!validDate) Text(stringResource(Res.string.episode_bad_air), color = MaterialTheme.colorScheme.error)
    }
}

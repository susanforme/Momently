package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource

private data class Event(val key: String, val date: LocalDate?, val hit: MediaHit, val minutes: Int? = null)

// Only logged experiences have a place in the timeline. Status flags and prior totals are not events.
private fun MediaLibrary.eventDays() = combine(
    movies.entries, games.games, series.entries, music.songs,
) { films, games, shows, songs ->
    buildList {
        for (film in films) for (watch in film.watches) {
            val hit = MediaHit(MediaKind.MOVIE, film.id, film.title, watch.note)
            add(Event("film-${watch.id}", watch.date, hit))
        }
        for (game in games) for (session in game.sessions) {
            val hit = MediaHit(MediaKind.GAME, game.id, game.details.title, game.details.platform)
            add(Event("game-${session.id}", session.date, hit, session.minutes))
        }
        for (show in shows) for (season in show.seasons) for (episode in season.episodes) {
            for (watch in episode.watches) {
                val detail = listOf("S${season.number}E${episode.number}", watch.note).filter { it.isNotBlank() }
                val hit = MediaHit(MediaKind.SERIES, show.id, show.details.title, detail.joinToString(" · "))
                add(Event("episode-${watch.id}", watch.date, hit))
            }
        }
        for (song in songs) for (listen in song.listens) {
            val detail = listOf(song.details.artist, listen.note).filter { it.isNotBlank() }.joinToString(" · ")
            val hit = MediaHit(MediaKind.MUSIC, song.id, song.details.title, detail)
            add(Event("song-${listen.id}", listen.date, hit))
        }
    }.groupBy { it.date }.entries.sortedByDescending { it.key }
}.flowOn(Dispatchers.Default)

@Composable
internal fun ActivityTimeline(library: MediaLibrary, back: () -> Unit, open: (MediaHit) -> Unit) {
    val days = remember(library) { library.eventDays() }
    val gutter = if (LocalShellCompact.current) 16.dp else 24.dp
    Column(Modifier.fillMaxSize()) {
        SectionTitle(stringResource(Res.string.shell_records), back, Modifier.padding(vertical = 6.dp))
        HorizontalDivider()
        RecordFeed(days) { groups ->
            if (groups.isEmpty()) {
                Text(
                    stringResource(Res.string.shell_no_events), Modifier.padding(gutter),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = gutter)) {
                    groups.forEach { (date, events) ->
                        item(key = "day-$date", contentType = "date") {
                            Text(
                                date?.toString() ?: stringResource(Res.string.unknown_date),
                                Modifier.padding(top = 18.dp, bottom = 8.dp).semantics { heading() },
                                style = MaterialTheme.typography.titleMedium,
                            )
                            HorizontalDivider()
                        }
                        items(events, key = { it.key }, contentType = { "event" }) { event ->
                            val hit = if (event.minutes == null) event.hit else {
                                val duration = stringResource(Res.string.shell_play_time, event.minutes)
                                event.hit.copy(subtitle = listOf(event.hit.subtitle, duration)
                                    .filter { it.isNotBlank() }.joinToString(" · "))
                            }
                            MediaResult(hit, "activity-${event.key}", open)
                        }
                    }
                }
            }
        }
    }
}

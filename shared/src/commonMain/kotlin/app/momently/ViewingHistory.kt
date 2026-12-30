package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.momently.media.Movie
import app.momently.media.Watch
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

private object TimelinePage : NavigationEventInfo()

internal data class TimelineEntry(val movie: Movie, val watch: Watch)

// Sort days rather than every event. Null dates form the last group.
internal fun timelineDays(movies: List<Movie>) = movies.asSequence()
    .flatMap { movie -> movie.watches.asSequence().map { TimelineEntry(movie, it) } }
    .groupBy { it.watch.date }
    .entries.sortedByDescending { it.key }

@Composable
internal fun ViewingHistory(
    movies: List<Movie>,
    onBack: () -> Unit,
    onSelect: (movieId: String, watchId: String) -> Unit,
) {
    val days = remember(movies) { timelineDays(movies) }
    val back = remember { FocusRequester() }
    if (LocalNavigationEventDispatcherOwner.current != null) {
        NavigationBackHandler(
            state = rememberNavigationEventState(TimelinePage),
            onBackCompleted = onBack,
        )
    }
    Column(
        Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
                onBack()
                true
            } else false
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().padding(horizontal = Gutter)) {
            StitchTextButton(onBack, Modifier.focusRequester(back).testTag("timelineBack")) {
                StitchIcon(Glyph.Back)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(Res.string.back_library))
            }
            LaunchedEffect(Unit) { back.requestFocus() }
            LazyColumn(
                Modifier.fillMaxSize().testTag("viewingTimeline"),
                contentPadding = PaddingValues(bottom = Gutter),
            ) {
                item(key = "title") {
                    Text(
                        stringResource(Res.string.viewing_timeline),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (days.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            stringResource(Res.string.timeline_empty),
                            Modifier.padding(vertical = Gutter),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                days.forEach { (date, events) ->
                    item(key = "date:$date", contentType = "day") {
                        Row(Modifier.padding(top = 24.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(date?.toString() ?: stringResource(Res.string.unknown_date), Modifier.semantics { heading() },
                                style = MaterialTheme.typography.labelLarge)
                            HorizontalDivider(Modifier.weight(1f))
                        }
                    }
                    items(events, key = { "watch:${it.watch.id}" }, contentType = { "watch" }) { entry ->
                        val (movie, watch) = entry
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("timelineEntry").clip(MovieCorner)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = stringResource(Res.string.edit_watch),
                                ) { onSelect(movie.id, watch.id) }
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MovieArt(movie, Modifier.width(48.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    listOfNotNull(movie.title, movie.year).joinToString("  ·  "),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                if (watch.note.isNotBlank()) {
                                    Text(
                                        watch.note,
                                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow, MovieCorner)
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            StitchIcon(Glyph.Edit, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

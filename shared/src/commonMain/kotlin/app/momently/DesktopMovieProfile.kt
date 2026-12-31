package app.momently

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import org.jetbrains.compose.resources.stringResource

@Composable
private fun MovieColumns(columns: Int, count: Int, gap: Int = 12, compactCards: Boolean = false, item: @Composable (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val perRow = if (LocalShellCompact.current && compactCards) {
            if (maxWidth >= 280.dp * layoutFontScale) 2 else 1
        } else (maxWidth / (224.dp * layoutFontScale)).toInt().coerceIn(1, columns)
        Column(verticalArrangement = Arrangement.spacedBy(gap.dp)) {
            for (start in 0 until count step perRow) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap.dp)) {
                    repeat(perRow) { column ->
                        val index = start + column
                        Box(Modifier.weight(1f)) { if (index < count) item(index) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MovieCredits(movie: Movie, source: MetadataCandidate?, director: String) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalShellCompact.current
    val info = source?.screen
    val cast = movie.details.cast.ifBlank { info?.cast.orEmpty() }
    val people = remember(director, cast) {
        fun names(value: String) = value.split("、", ", ", "，", " / ", " · ", "; ", "；", "\n")
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        names(director).map { it to Res.string.movie_directors } + names(cast).map { it to Res.string.movie_cast }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MoviePageHeading(stringResource(Res.string.movie_page_people))
        if (people.isEmpty()) Text(stringResource(Res.string.movie_page_no_people), style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant)
        else MovieColumns(3, people.size, if (compact) 8 else 12, compactCards = true) { index ->
            val (name, role) = people[index]
            ShelfRows {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(if (compact) 36.dp else 40.dp).background(colors.surfaceContainerLow, CircleShape),
                        contentAlignment = Alignment.Center) { Text(name.take(1), style = MaterialTheme.typography.titleMedium) }
                    Column(Modifier.weight(1f)) {
                        Text(name, style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge)
                        Text(stringResource(role), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
    ShelfRows {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MoviePageHeading(stringResource(Res.string.movie_page_release))
            val facts = listOf(
                stringResource(Res.string.movie_premiere) to (movie.details.premiereDate?.toString() ?: info?.date.orEmpty()),
                stringResource(Res.string.movie_page_edition) to movie.listEdition()?.name.orEmpty(),
                stringResource(Res.string.movie_page_region) to info?.countries.orEmpty(),
                stringResource(Res.string.movie_page_language) to info?.language.orEmpty(),
            )
            MovieColumns(2, facts.size) { index ->
                val (key, value) = facts[index]
                Column {
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(key, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        Text(value.ifBlank { "—" }, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelMedium)
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
internal fun DesktopMovieProfile(
    movie: Movie, watches: List<Watch>, saving: Boolean, changeSeen: (Boolean) -> Unit,
    edit: (Editor, String?) -> Unit, review: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dated = watches.filter { it.date != null }
    ShelfRows {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            MoviePageHeading(stringResource(Res.string.movie_page_personal))
            MovieColumns(2, 4, gap = 16) { index ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val caption = when (index) {
                        0 -> Res.string.choose_status
                        1 -> Res.string.my_rating
                        2 -> Res.string.movie_page_first
                        else -> Res.string.movie_page_latest
                    }
                    Text(stringResource(caption), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    when (index) {
                        0 -> MovieStatusChoice(movie.watched, !saving && watches.isEmpty(), inDetails = true, choose = changeSeen)
                        1 -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                            itemVerticalAlignment = Alignment.CenterVertically) {
                            StitchIcon(Glyph.Star, Modifier.size(16.dp), colors.secondary)
                            Text(movie.rating?.let { personalRatingScale.label(it) } ?: stringResource(Res.string.shelf_unrated),
                                Modifier.testTag("movieProfileRating"), style = MaterialTheme.typography.titleMedium)
                            StitchTextButton({ edit(Editor.Rating, null) }, Modifier.testTag("editRating")) {
                                Text(stringResource(Res.string.edit_rating))
                            }
                        }
                        else -> {
                            // Correct a solitary undated viewing instead of silently adding a duplicate.
                            val watch = (if (index == 2) dated.lastOrNull() else dated.firstOrNull()) ?: watches.singleOrNull()
                            val date = watch?.date?.toString() ?: "—"
                            Row(Modifier.fillMaxWidth().background(colors.surfaceContainerLow, PanelShape)
                                .clickable(enabled = !saving, role = Role.Button) {
                                    if (watch == null) edit(Editor.Watch, null) else edit(Editor.Edit, watch.id)
                                }.heightIn(min = 36.dp).padding(horizontal = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(date, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace)
                                if (index == 2) StitchIcon(Glyph.Calendar, Modifier.size(16.dp), colors.onSurfaceVariant)
                                else StitchTextButton({
                                    if (watch == null) edit(Editor.Watch, null) else edit(Editor.EditToday, watch.id)
                                }, Modifier.testTag("movieToday"), enabled = !saving) {
                                    Text(stringResource(Res.string.movie_page_today), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
            MoviePageHeading(stringResource(Res.string.movie_page_notes)) {
                SettingsAction(stringResource(Res.string.movie_page_edit_notes), "editShortReview", Glyph.Edit,
                    enabled = !saving, click = review)
            }
            Text(movie.details.review.ifBlank { "—" }, Modifier.fillMaxWidth().testTag("filmReview")
                .background(colors.surfaceContainerLow, MovieCorner).padding(12.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

internal val LocalMovieGallery = staticCompositionLocalOf { false }

@Composable
internal fun DesktopMovieGallery(ref: MediaRef, open: () -> Unit) {
    val store = LocalSources.current.store
    val colors = MaterialTheme.colorScheme
    val roles = listOf(ArtworkRole.COVER, ArtworkRole.BACKDROP, ArtworkRole.LOGO)
    val pictures by remember(ref, store) {
        combine(roles.map { store.artwork(ref, it) }) { entries ->
            roles.zip(entries.toList()).mapNotNull { (role, picture) ->
                picture?.takeIf { it.bytes != null }?.let { role to it }
            }
        }.catch { emit(emptyList()) }
    }.collectAsState(emptyList())
    val compact = LocalShellCompact.current
    val heading = stringResource(Res.string.movie_page_pictures)
    val upload = stringResource(Res.string.movie_page_upload)
    Column(Modifier.padding(top = if (compact) 0.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
        if (compact) MoviePageHeading("$heading (${pictures.size})") {
            StitchTextButton(open, Modifier.testTag("artworkOpen"), contentPadding = PaddingValues(4.dp)) {
                StitchIcon(Glyph.Download, Modifier.size(15.dp).rotate(180f))
                Spacer(Modifier.width(4.dp))
                Text(upload, style = MaterialTheme.typography.labelSmall)
            }
        } else MoviePageHeading(heading, stringResource(Res.string.movie_page_picture_count, pictures.size)) {
            SettingsAction(upload, "artworkOpen", Glyph.Plus, click = open)
        }
        MovieColumns(3, pictures.size, if (compact) 8 else 12, compactCards = true) { index ->
            val (role, picture) = pictures[index]
            val label = stringResource(role.labelResource)
            ShelfRows {
                CoverImage(picture, label, Modifier.fillMaxWidth().aspectRatio(16f / 9)
                    .background(colors.surfaceContainerLow))
                Text(label, Modifier.padding(if (compact) 8.dp else 12.dp),
                    style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

package app.momently

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import app.momently.media.*
import app.momently.resources.*
import kotlin.time.Clock
import kotlinx.datetime.*
import org.jetbrains.compose.resources.stringResource

internal val MovieCorner = RoundedCornerShape(12.dp)

@Composable
internal fun MovieArt(movie: Movie, modifier: Modifier, shadow: Dp = 2.dp, shape: RoundedCornerShape = MovieCorner) {
    MediaArtwork(MediaRef(MediaKind.MOVIE, movie.id), movie.title,
        modifier.aspectRatio(2f / 3f).shadow(shadow, shape).clip(shape))
}

@Composable
internal fun EmptyMovieShelf(onAdd: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().readingSurface(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.padding(bottom = 24.dp).size(188.dp, 124.dp), contentAlignment = Alignment.Center) {
                listOf(-1, 1, 0).forEach { side ->
                    val ink = when (side) {
                        -1 -> colors.tertiary
                        1 -> colors.secondary
                        else -> colors.primary
                    }
                    Box(Modifier.offset(x = (side * 38).dp, y = if (side == 0) 0.dp else 7.dp)
                        .rotate(side * 13f).size(76.dp, 110.dp)
                        .shadow(5.dp, MovieCorner).background(colors.surfaceContainerLowest)
                        .background(Brush.linearGradient(listOf(ink.copy(alpha = .13f), ink.copy(alpha = .32f)))),
                        contentAlignment = Alignment.Center) {
                        if (side == 0) {
                            StitchIcon(Glyph.Movie, Modifier.size(36.dp), colors.primary)
                        }
                    }
                }
            }
            Text(stringResource(Res.string.start_title), style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(stringResource(Res.string.start_hint), Modifier.padding(top = 8.dp, bottom = 20.dp),
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = colors.onSurfaceVariant)
            StitchButton(onAdd, Modifier.heightIn(min = 48.dp).testTag("addMovie"), shape = MovieCorner) {
                StitchIcon(Glyph.Plus, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(Res.string.add_first_movie))
            }
        }
    }
}

@Composable
internal fun MoviePoster(movie: Movie, compact: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val overlay = artworkScene()
    val revealTitle = (hovered || focused) && !compact
    val still = !allowTitleMarquee
    val favorite = if (movie.favorite) stringResource(Res.string.favorite_label) else null
    Column(modifier.fillMaxWidth().testTag("movieCard").pointerHoverIcon(PointerIcon.Hand).semantics {
        if (favorite != null) stateDescription = favorite
    }.clickable(
        interactionSource = interaction, indication = LocalIndication.current, role = Role.Button, onClick = onClick,
    )) {
        Box {
            MovieArt(movie, Modifier.fillMaxWidth(), if (hovered || focused) 6.dp else 2.dp)
            if (overlay != null) ArtworkMeta(overlay, movieDate(movie), movie.rating, compact)
            if (movie.favorite && (hovered || focused)) {
                Surface(Modifier.align(Alignment.TopEnd).padding(8.dp), shape = RoundedCornerShape(20.dp),
                    color = colors.surfaceContainerLowest.copy(alpha = .94f)) {
                    StitchIcon(Glyph.Heart, Modifier.padding(6.dp).size(16.dp))
                }
            }
        }
        if (layoutFontScale > 1.25f) {
            Text(movie.title, Modifier.fillMaxWidth().padding(top = 8.dp).testTag("moviePosterTitle"),
                style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(movie.year, movieDate(movie)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            movie.rating?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    CollectionScore(it)
                }
            }
            return@Column
        }
        Row(Modifier.fillMaxWidth().padding(top = if (compact) 6.dp else 8.dp)
            .heightIn(min = if (compact && overlay == null) 48.dp else 0.dp),
            verticalAlignment = if (compact) Alignment.Top else Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val lines = if (compact) 2 else 1
            Text(movie.title, Modifier.weight(1f).then(if (revealTitle && !still) Modifier.basicMarquee() else Modifier),
                style = MaterialTheme.typography.titleMedium,
                maxLines = if (revealTitle && still) Int.MAX_VALUE else lines, overflow = TextOverflow.Ellipsis)
            movie.year?.let { NumberLabel(it.toString(), if (compact) Modifier.padding(top = 2.dp) else Modifier) }
        }
        if (overlay == null) PosterMeta(movieDate(movie), movie.rating, Modifier.padding(top = 4.dp))
    }
}

// Keep metadata outside artwork when the user needs larger type.
@Composable
internal fun artworkScene() = LocalThemeScene.current.takeIf { layoutFontScale <= 1.25f }

@Composable
internal fun BoxScope.ArtworkMeta(scene: ThemeScene, date: String?, rating: Int?, compact: Boolean) {
    if (date == null && rating == null) return
    val shade = scene.artworkShade
    val gradient = Brush.verticalGradient(listOf(shade.copy(alpha = 0f), shade.copy(alpha = .45f), shade.copy(alpha = .9f)))
    Box(Modifier.matchParentSize().clip(MovieCorner)) {
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(gradient)
                .padding(horizontal = if (compact) 8.dp else 10.dp)
                .padding(top = if (compact) 24.dp else 28.dp, bottom = if (compact) 6.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(date.orEmpty(), Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (rating != null) {
                StitchIcon(Glyph.Star, Modifier.size(14.dp), scene.artworkStar)
                Text(personalRatingScale.number(rating, decimal = true), color = Color.White,
                    style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@Composable
internal fun PosterMeta(date: String?, rating: Int?, modifier: Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (date != null) {
            StitchIcon(Glyph.Clock, Modifier.size(14.dp), muted)
            Text(date, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else Spacer(Modifier.weight(1f))
        rating?.let { CollectionScore(it) }
    }
}

@Composable
private fun movieDate(movie: Movie): String {
    val date = movie.watches.mapNotNull { it.date }.maxOrNull()
        ?: return stringResource(when {
            movie.watches.isNotEmpty() -> Res.string.unknown_date
            movie.watched -> Res.string.filter_watched
            else -> Res.string.filter_later
        })
    return CollectionDate(date)
}

@Composable
internal fun CollectionDate(date: LocalDate): String {
    if (LocalAppearance.current?.records?.relative == false)
        return stringResource(Res.string.film_full_day, date.year, date.month.number, date.day)
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    return when (val elapsed = date.daysUntil(today)) {
        0 -> stringResource(Res.string.film_today)
        1 -> stringResource(Res.string.film_yesterday)
        in 2..6 -> stringResource(Res.string.film_days, elapsed)
        else -> if (date.year == today.year) stringResource(Res.string.film_day, date.month.number, date.day)
            else stringResource(Res.string.film_full_day, date.year, date.month.number, date.day)
    }
}

@Composable
internal fun CollectionScore(rating: Int, showScale: Boolean = true) {
    val scale = personalRatingScale
    val number = scale.number(rating, decimal = true)
    StitchIcon(Glyph.Star, Modifier.size(14.dp), MaterialTheme.colorScheme.secondary)
    Text(number, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold)
    if (showScale) NumberLabel("/" + scale.maximum)
}

@Composable
private fun NumberLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// Never assign a multi-edition movie to an arbitrary cut when the last viewing is unlabelled.
internal fun Movie.listEdition(): EditionDraft? {
    val latest = watches.filter { it.date != null }.maxByOrNull { checkNotNull(it.date) }
    val editionId = latest?.editionId ?: return editions.singleOrNull()?.details
    return editions.firstOrNull { it.id == editionId }?.details
}

@Composable
private fun MovieListCaption(movie: Movie) {
    val edition = movie.listEdition()
    val label = when {
        edition != null -> listOfNotNull(edition.name, edition.runtimeMinutes?.let {
            stringResource(Res.string.duration_minutes, it.toString())
        }).joinToString(" · ")
        movie.watches.isNotEmpty() -> stringResource(Res.string.history_label) + " · " +
            stringResource(Res.string.film_watch_count, movie.watches.size)
        else -> return
    }
    Text(label, Modifier.padding(top = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun MovieTableHeader(dateWidth: Dp) {
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val style = MaterialTheme.typography.labelSmall
            val tint = MaterialTheme.colorScheme.onSurfaceVariant
            Text(stringResource(Res.string.film_title), Modifier.weight(1f), style = style, color = tint)
            Text(stringResource(Res.string.film_year), Modifier.width(72.dp), style = style, color = tint)
            Text(stringResource(Res.string.last_viewing), Modifier.width(dateWidth), style = style, color = tint)
            Text(stringResource(Res.string.film_score), Modifier.width(88.dp), style = style, color = tint)
            Text(stringResource(Res.string.film_actions), Modifier.width(132.dp),
                style = style, color = tint, textAlign = TextAlign.End)
        }
        HorizontalDivider()
    }
}

@Composable
internal fun MovieListRow(
    movie: Movie, compact: Boolean, dateWidth: Dp, onClick: () -> Unit, modifier: Modifier,
    hasDifference: Boolean, onWatch: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val actionInteraction = remember { MutableInteractionSource() }
    val actionHovered by actionInteraction.collectIsHoveredAsState()
    val actionFocused by actionInteraction.collectIsFocusedAsState()
    val score = movie.rating?.let { personalRatingScale.label(it, decimal = true) }
    val stackScore = compact && layoutFontScale > 1.25f
    Column {
        Row(modifier.fillMaxWidth().testTag("movieCard").pointerHoverIcon(PointerIcon.Hand).clip(MovieCorner)
            .background(when {
                focused -> colors.focusFill
                hovered || actionFocused || actionHovered -> colors.surfaceContainerLow
                else -> colors.surfaceContainerLowest
            })
            .clickable(interactionSource = interaction, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (compact) 0.dp else 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                MovieArt(movie, Modifier.width(40.dp), shape = RoundedCornerShape(8.dp))
                Column(Modifier.weight(1f)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(movie.title, maxLines = if (focused) Int.MAX_VALUE else if (compact) 2 else 1,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        if (hasDifference) {
                            Text(stringResource(Res.string.film_difference), Modifier.align(Alignment.CenterVertically)
                                .testTag("movieDifference-" + movie.id)
                                .background(colors.secondaryContainer, RoundedCornerShape(50))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall, color = colors.onSecondaryContainer)
                        }
                    }
                    if (compact) {
                        NumberLabel(listOfNotNull(movie.year, movieDate(movie)).joinToString(" · "))
                        if (stackScore && score != null) NumberLabel(score)
                    } else MovieListCaption(movie)
                }
            }
            if (!compact) {
                NumberLabel(movie.year?.toString() ?: "—", Modifier.width(72.dp))
                Text(movieDate(movie), Modifier.width(dateWidth), style = MaterialTheme.typography.bodyMedium)
            }
            if (!stackScore) Text(score ?: stringResource(Res.string.unrated_label), if (compact) Modifier else Modifier.width(88.dp),
                style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
            Row(if (compact) Modifier else Modifier.width(132.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                if (!compact) {
                    val label = stringResource(Res.string.record_watch)
                    val showAction = hasDifference || hovered || focused || actionHovered || actionFocused
                    val highlight = actionFocused || actionHovered
                    StitchOutlinedButton(onWatch, Modifier.widthIn(max = 106.dp)
                        .then(if (layoutFontScale > 1f) Modifier.heightIn(min = 28.dp) else Modifier.height(28.dp))
                        .alpha(if (showAction) 1f else 0f).testTag("movieListWatch-" + movie.id)
                        .semantics { contentDescription = label + " · " + movie.title },
                        interactionSource = actionInteraction,
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (highlight) colors.primary else colors.surfaceContainerLowest,
                            contentColor = if (highlight) colors.onPrimary else colors.onSurface,
                        ),
                        border = BorderStroke(1.dp, if (highlight) colors.primary else colors.outlineVariant),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                        Text(label, style = MaterialTheme.typography.labelSmall)
                    }
                }
                StitchIcon(Glyph.ChevronRight, Modifier.size(18.dp), colors.onSurfaceVariant)
            }
        }
        HorizontalDivider()
    }
}

package app.momently

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.momently.media.MusicArtist
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun AlbumCredits(group: MusicGroup, people: List<MusicArtist>, compact: Boolean) {
    val album = requireNotNull(group.album)
    val artists = remember(group, people) {
        val byId = people.associateBy { it.id }
        val credits = linkedMapOf(album.artistId to album.artist)
        group.songs.forEach { song ->
            credits[song.artistId] = song.details.artist
            song.collaboratorIds.zip(song.details.collaborators).forEach { (id, name) -> credits[id] = name }
        }
        credits.map { (id, name) -> byId[id] ?: MusicArtist(id, name) }
    }
    val genres = remember(group) { group.songs.map { it.details.genre }.filter(String::isNotBlank).distinct() }
    val colors = MaterialTheme.colorScheme
    val lead = stringResource(Res.string.album_board_artist)
    val guest = stringResource(Res.string.album_board_guests)
    Column(Modifier.fillMaxWidth().testTag("albumCredits"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (compact) {
            Column(Modifier.fillMaxWidth().border(1.dp, colors.outlineVariant, PanelShape)) {
                artists.forEachIndexed { index, artist ->
                    if (index > 0) HorizontalDivider()
                    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(artist.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            Text(if (index == 0) lead else guest, color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        } else {
            BoardHeading(stringResource(Res.string.album_credit_heading))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = (maxWidth / (230.dp * layoutFontScale)).toInt().coerceIn(1, 3)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    artists.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { artist ->
                                Row(Modifier.weight(1f).border(1.dp, colors.outlineVariant, PanelShape)
                                    .semantics(mergeDescendants = true) {}.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    val avatar = Modifier.size(40.dp).clip(CircleShape).background(colors.surfaceContainerLow)
                                    if (artist.avatar != null) ArtistPortrait(artist, avatar)
                                    else Box(avatar, contentAlignment = Alignment.Center) {
                                        val initial = artist.name.take(if (artist.name.firstOrNull()?.isHighSurrogate() == true) 2 else 1)
                                        Text(initial, style = MaterialTheme.typography.labelMedium)
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(artist.name, style = MaterialTheme.typography.titleMedium)
                                        Text(if (artist.id == album.artistId) lead else guest,
                                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        if (genres.isNotEmpty() || !compact && album.edition.isNotBlank()) {
            BoardCard(Modifier.fillMaxWidth(), shape = PanelShape) {
                if (!compact && album.edition.isNotBlank()) {
                    BoardHeading(stringResource(Res.string.album_board_versions))
                    Text(album.edition, style = MaterialTheme.typography.bodyMedium)
                }
                if (genres.isNotEmpty()) {
                    BoardHeading(stringResource(Res.string.music_genre))
                    Text(genres.joinToString(" / "), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

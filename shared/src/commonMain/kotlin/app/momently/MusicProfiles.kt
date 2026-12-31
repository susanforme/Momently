package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.momently.media.*
import app.momently.resources.*
import kotlinx.coroutines.flow.catch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal fun MusicArtist.disambiguation() =
    listOf(aliases.firstOrNull() ?: source.ifEmpty { bio.lineSequence().firstOrNull().orEmpty().take(40) }, id.take(8))
        .filter(String::isNotBlank).joinToString(" · ")

@Composable
internal fun ArtistPortrait(person: MusicArtist, modifier: Modifier) {
    val store = LocalSources.current.store
    val image by remember(store, person.avatar) {
        store.artwork(MediaRef(MediaKind.MUSIC, requireNotNull(person.avatar)), ArtworkRole.ARTIST).catch { emit(null) }
    }.collectAsState(null)
    val art = image
    if (art?.bytes != null) CoverImage(art, person.name, modifier)
    else ArtworkFallback(MediaKind.MUSIC, person.name, modifier)
}

@Composable
private fun CatalogText(value: String, label: StringResource, tag: String, multi: Boolean = false, change: (String) -> Unit) {
    StitchTextField(value, change, Modifier.fillMaxWidth().testTag(tag), singleLine = !multi, maxLines = if (multi) 5 else 1,
        label = { Text(stringResource(label)) })
}

@Composable
internal fun ArtistChoices(options: List<MusicArtist>, selected: String?, choose: (String) -> Unit) {
    Text(stringResource(Res.string.catalog_pick_artist), style = MaterialTheme.typography.labelLarge)
    var limit by rememberSaveable { mutableIntStateOf(10) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.take(limit).forEach { artist ->
            StitchChoice(selected == artist.id, { choose(artist.id) }, {
                Text(artist.name + " · " + artist.disambiguation())
            }, Modifier.testTag("chooseArtist-" + artist.id))
        }
        if (options.size > limit) StitchTextButton({ limit += 10 }) { Text(stringResource(Res.string.catalog_more)) }
    }
}

@Composable
internal fun AlbumChoices(options: List<MusicAlbum>, selected: String?, choose: (String) -> Unit) {
    Text(stringResource(Res.string.catalog_pick_album), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { album ->
            StitchChoice(selected == album.id, { choose(album.id) }, {
                Text(listOf(album.title, album.edition, album.id.take(8)).filter(String::isNotBlank).joinToString(" · "))
            }, Modifier.testTag("chooseAlbum-" + album.id))
        }
    }
}

@Composable
internal fun MusicCatalogActions(
    library: MusicLibrary, view: MusicView, people: List<MusicArtist>, releases: List<MusicAlbum>, entries: List<Song>,
    browsing: ShelfBrowsing, openAlbum: (String) -> Unit,
) {
    var add by rememberSaveable { mutableStateOf(false) }
    var removed by rememberSaveable { mutableStateOf(false) }
    val artist = view == MusicView.Artists
    val trash = remember(releases) { releases.filter { it.trashed } }
    if (artist) {
        val label = stringResource(Res.string.catalog_add_artist)
        if (LocalShellCompact.current) {
            StitchIconButton({ add = true }, Modifier.testTag("newArtist").semantics { contentDescription = label }) {
                StitchIcon(Glyph.Plus, Modifier.size(20.dp))
            }
        } else CollectionAdd(label, "newArtist", { add = true })
    } else {
        val order = listOf(Res.string.shelves_title, Res.string.catalog_latest, Res.string.shelf_listen_count)
            .map { stringResource(it) }
        val options = order.mapIndexed { index, label ->
            SelectOption(stringResource(Res.string.shelves_sort, label), "musicDirectorySearchOrder$index",
                browsing.order == index)
        } + SelectOption(stringResource(Res.string.catalog_add_album), "newAlbum", false, dividerBefore = true) +
            if (trash.isEmpty()) emptyList() else listOf(
                SelectOption(stringResource(Res.string.catalog_removed) + " · " + trash.size, "albumTrash", false)
            )
        StitchSelect(stringResource(Res.string.music_album_actions, order[browsing.order]),
            "musicDirectorySearchSort", options, icon = Glyph.More, iconOnly = true) { index ->
            when {
                index < order.size -> browsing.order = index
                index == order.size -> add = true
                else -> removed = true
            }
        }
    }
    if (add) {
        if (artist) ArtistForm(library, null, entries, { add = false })
        else AlbumForm(library, null, people, entries, openAlbum) { add = false }
    }
    if (removed) {
        var choice by rememberSaveable { mutableStateOf<String?>(null) }
        EntryDialog(stringResource(Res.string.catalog_removed), false, trash.any { it.id == choice },
            { removed = false }, { library.setAlbumTrashed(requireNotNull(choice), false) }) {
            Text(stringResource(Res.string.catalog_restore))
            trash.forEach { album ->
                StitchChoice(choice == album.id, { choice = album.id }, {
                    Text(listOf(album.artist, album.title, album.edition, album.id.take(8)).filter(String::isNotBlank).joinToString(" · "))
                }, Modifier.testTag("restoreAlbum-" + album.id))
            }
        }
    }
}

@Composable
internal fun ArtistForm(
    library: MusicLibrary, artist: MusicArtist?, entries: List<Song>, dismiss: () -> Unit, saved: (String) -> Unit = {},
) {
    val original = artist?.let { ArtistDraft(it.name, it.aliases, it.bio, it.avatar, it.source) } ?: ArtistDraft("")
    var name by rememberSaveable { mutableStateOf(original.name) }
    var aliases by rememberSaveable { mutableStateOf(original.aliases.joinToString("\n")) }
    var bio by rememberSaveable { mutableStateOf(original.bio) }
    var avatar by rememberSaveable { mutableStateOf(original.avatar) }
    var source by rememberSaveable { mutableStateOf(original.source) }
    var picker by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("") }
    val names = aliases.lines().map(String::trim).filter(String::isNotBlank)
    val next = ArtistDraft(name, names, bio, avatar, source)
    val valid = validReleaseLabel(name.trim()) && names.size <= MAX_MUSIC_CREDITS && names.all(::validReleaseLabel) &&
        names.distinct().size == names.size && name.trim() !in names &&
        (source.isBlank() || source.trim().matches(Regex("[A-Za-z0-9_.:-]{1,256}")))
    EntryDialog(stringResource(if (artist == null) Res.string.catalog_add_artist else Res.string.catalog_artist_edit),
        original != next, valid, dismiss, { saved(library.saveArtist(artist?.id, next)) }) {
        CatalogText(name, Res.string.catalog_artist_name, "artistName") { name = it }
        CatalogText(aliases, Res.string.catalog_aliases, "artistAliases", true) { aliases = it }
        CatalogText(bio, Res.string.catalog_bio, "artistBio", true) { bio = it }
        CatalogText(source, Res.string.catalog_source, "artistSource") { source = it }
        if (!valid && name.isNotBlank()) Text(stringResource(Res.string.catalog_invalid), color = MaterialTheme.colorScheme.error)
        if (entries.isNotEmpty()) StitchTextButton({ picker = !picker }) { Text(stringResource(Res.string.catalog_portrait)) }
        if (picker) {
            CatalogText(filter, Res.string.music_title, "portraitFilter") { filter = it }
            entries.filter { it.matches(filter) }.take(10).forEach { song ->
                StitchChoice(avatar == song.id, { avatar = song.id }, { Text(song.details.title + " · " + song.details.artist) })
            }
        }
        if (avatar != null) {
            ArtistPortrait(MusicArtist("", name, avatar = avatar), Modifier.size(72.dp))
            StitchTextButton({ avatar = null }) { Text(stringResource(Res.string.catalog_clear_portrait)) }
        }
    }
}

@Composable
internal fun AlbumForm(
    library: MusicLibrary, album: MusicAlbum?, people: List<MusicArtist>, entries: List<Song>,
    created: (String) -> Unit = {}, dismiss: () -> Unit,
) {
    var title by rememberSaveable { mutableStateOf(album?.title.orEmpty()) }
    var edition by rememberSaveable { mutableStateOf(album?.edition.orEmpty()) }
    var artist by rememberSaveable { mutableStateOf(album?.artistId) }
    var query by rememberSaveable { mutableStateOf("") }
    var create by rememberSaveable { mutableStateOf(false) }
    var rating by rememberSaveable { mutableStateOf(album?.rating?.let(::ratingText).orEmpty()) }
    var favorite by rememberSaveable { mutableStateOf(album?.favorite == true) }
    var review by rememberSaveable { mutableStateOf(album?.review.orEmpty()) }
    val original = album?.let { AlbumDraft(it.title, it.artistId, it.edition, it.rating, it.favorite, it.review) } ?: AlbumDraft("", "")
    val next = AlbumDraft(title, artist.orEmpty(), edition, parseRating(rating.trim()), favorite, review)
    val selected = people.firstOrNull { it.id == artist }
    val valid = selected != null && validReleaseLabel(title.trim()) && (edition.isBlank() || validReleaseLabel(edition.trim())) &&
        (rating.isBlank() || next.rating != null)
    EntryDialog(stringResource(if (album == null) Res.string.catalog_add_album else Res.string.catalog_album_edit),
        original != next, valid, dismiss, {
            val saved = library.saveAlbum(album?.id, next)
            if (album == null) created(saved)
        }) {
        CatalogText(title, Res.string.stitch_album_name, "catalogAlbumName") { title = it }
        CatalogText(edition, Res.string.catalog_edition, "catalogEdition") { edition = it }
        if (selected != null) {
            StitchTextButton({ artist = null }, Modifier.testTag("switchArtist")) {
                Text(selected.name + " · " + selected.disambiguation() + " · " + stringResource(Res.string.edit_label))
            }
        } else {
            CatalogText(query, Res.string.catalog_link, "catalogArtistQuery") { query = it }
            val options = people.filter { it.name.contains(query.trim(), true) || it.aliases.any { name -> name.contains(query.trim(), true) } }
            if (options.isNotEmpty()) ArtistChoices(options, null) { artist = it }
            StitchTextButton({ create = true }, Modifier.testTag("createAlbumArtist")) { Text(stringResource(Res.string.catalog_add_artist)) }
        }
        if (album != null && artist != null && artist != album.artistId) Text(stringResource(Res.string.catalog_change_artist))
        RatingField(rating) { rating = it }
        FavoriteField(favorite) { favorite = it }
        CatalogText(review, Res.string.catalog_review, "catalogAlbumReview", true) { review = it }
    }
    if (create) ArtistForm(library, null, entries, { create = false }) { artist = it }
}

@Composable
internal fun MusicProfile(library: MusicLibrary, people: List<MusicArtist>, entries: List<Song>, group: MusicGroup) {
    var edit by rememberSaveable { mutableStateOf(false) }
    var trash by rememberSaveable { mutableStateOf(false) }
    var history by rememberSaveable { mutableStateOf(true) }
    var logging by rememberSaveable { mutableStateOf<String?>(null) }
    val person = group.person
    val album = group.album
    if (person != null) {
        if (person.avatar != null) ArtistPortrait(person, Modifier.size(76.dp))
        listOf(person.aliases.joinToString(" · "), person.bio, person.source).filter(String::isNotBlank).forEach { Text(it) }
        StitchTextButton({ edit = true }, Modifier.testTag("editArtist")) { Text(stringResource(Res.string.catalog_artist_edit)) }
        if (edit) ArtistForm(library, person, entries, { edit = false })
    }
    if (album != null) {
        if (album.review.isNotBlank()) BoardCard(Modifier.fillMaxWidth(), muted = true, shape = PanelShape) {
            Text(stringResource(Res.string.album_review_heading), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall)
            Text(album.review, Modifier.testTag("albumReview"), style = MaterialTheme.typography.bodyMedium)
        }
        if (!LocalShellCompact.current) BoardHeading(stringResource(Res.string.album_board_profile))
        Text(stringResource(Res.string.album_board_first, album.listens.minOfOrNull { it.date }?.toString() ?: "—"),
            style = MaterialTheme.typography.bodySmall)
        ExperienceHistory(MediaKind.MUSIC, album.listens.size, "albumHistory", history) { history = !history }
        if (album.listens.isEmpty()) Text(stringResource(Res.string.music_empty),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (history && album.listens.isNotEmpty()) AlbumEvents(library, album.listens, removed = false) { logging = it }
        if (album.removedListens.isNotEmpty()) {
            var removed by rememberSaveable { mutableStateOf(false) }
            ExperienceHistory(MediaKind.MUSIC, album.removedListens.size, "removedAlbumHistory", removed,
                removed = true) { removed = !removed }
            if (removed) AlbumEvents(library, album.removedListens, removed = true) {}
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StitchTextButton({ edit = true }, Modifier.testTag("editAlbumProfile")) { Text(stringResource(Res.string.catalog_album_edit)) }
            StitchTextButton({ trash = true }, Modifier.testTag("removeAlbum")) { Text(stringResource(Res.string.catalog_trash)) }
        }
        if (group.songs.isEmpty()) Text(stringResource(Res.string.catalog_empty))
        if (edit) AlbumForm(library, album, people, entries) { edit = false }
        if (trash) EntryDialog(stringResource(Res.string.catalog_trash), false, true, { trash = false },
            { library.setAlbumTrashed(album.id, true) }) { Text(stringResource(Res.string.catalog_trash_hint)) }
        logging?.let { id ->
            val event = album.listens.firstOrNull { it.id == id }
            if (id.isEmpty() || event != null) AlbumListenForm(library, album, event) { logging = null }
            else LaunchedEffect(id) { logging = null }
        }
    }
}

@Composable
private fun AlbumEvents(library: MusicLibrary, events: List<Listen>, removed: Boolean, edit: (String) -> Unit) {
    var limit by rememberSaveable { mutableIntStateOf(3) }
    ShelfRows {
        events.take(limit).forEachIndexed { index, event ->
            key(event.id) {
                if (index > 0) HorizontalDivider()
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    AlbumEvent(library, event, removed) { edit(event.id) }
                }
            }
        }
        if (events.size > limit) StitchTextButton({ limit += 20 },
            Modifier.testTag(if (removed) "removedAlbumMoreHistory" else "albumMoreHistory")) {
            Text(stringResource(Res.string.record_more))
        }
    }
}

@Composable
private fun AlbumEvent(library: MusicLibrary, event: Listen, removed: Boolean, edit: () -> Unit) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val action = stringResource(if (removed) Res.string.catalog_event_restore else Res.string.catalog_event_remove)
    val description = listOf(event.date.toString(), event.note).filter(String::isNotBlank).joinToString(" · ")
    Text(description, Modifier.testTag("albumListen-" + event.id))
    FlowRow {
        if (!removed) StitchTextButton(edit, Modifier.testTag("albumListenEdit-" + event.id)) { Text(stringResource(Res.string.music_edit_listen)) }
        StitchTextButton({ confirm = true }) { Text(action) }
    }
    if (confirm) EntryDialog(action, false, true, { confirm = false },
        { library.setAlbumListenTrashed(event.id, !removed) }) { Text(description) }
}

@Composable
internal fun AlbumListenForm(library: MusicLibrary, album: MusicAlbum, original: Listen?, dismiss: () -> Unit) {
    key(album.id, original?.id) {
        val subtitle = listOf(album.artist, album.edition).filter(String::isNotBlank).joinToString(" · ")
        ListenForm(album.title, subtitle, album.listens, original, true, dismiss) { date, note ->
            library.saveAlbumListen(album.id, original?.id, date, note)
        }
    }
}

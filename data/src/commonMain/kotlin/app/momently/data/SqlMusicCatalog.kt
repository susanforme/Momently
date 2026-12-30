package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.time.Clock
import kotlin.uuid.Uuid

internal abstract class SqlMusicCatalog(private val database: MomentlyDatabase) : MusicLibrary {
    protected val catalog = database.musicCatalogQueries

    override val artists = catalog.allArtists().asFlow().mapToList(Dispatchers.IO).map { rows ->
        rows.map { row ->
            MusicArtist(
                row.id, row.name, row.aliases.orEmpty().lines().filter(String::isNotBlank),
                row.bio.orEmpty(), row.avatar, row.source.orEmpty(), independent = row.aliases != null,
            )
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    override val albums = catalog.allAlbums().asFlow().mapToList(Dispatchers.IO).map { rows ->
        rows.groupBy { it.id }.values.map { group ->
            val row = group.first()
            val (active, removed) = group.mapNotNull { event ->
                event.listenId?.let { Listen(it, LocalDate.parse(requireNotNull(event.listened_on)), event.note.orEmpty()) to event.removed }
            }.partition { it.second == null }
            MusicAlbum(
                row.id, row.title, row.artistId, row.name, row.edition.orEmpty(), row.rating?.toInt(),
                row.favorite == 1L, row.review.orEmpty(), active.map { it.first },
                row.trashed_at != null, removed.map { it.first }, independent = row.edition != null,
            )
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private suspend fun <T> write(block: () -> T) = withContext(Dispatchers.IO) {
        database.transactionWithResult { block() }
    }

    override suspend fun saveArtist(id: String?, draft: ArtistDraft): String = write {
        val name = draft.name.trim()
        require(validReleaseLabel(name))
        val aliases = draft.aliases.map(String::trim)
        require(aliases.size <= MAX_MUSIC_CREDITS && aliases.all(::validReleaseLabel))
        require(aliases.distinct().size == aliases.size && name !in aliases)
        val source = draft.source.trim()
        require(source.isEmpty() || source.matches(Regex("[A-Za-z0-9_.:-]{1,256}")))
        draft.avatar?.let { check(database.managementQueries.ownerState("MUSIC", it).executeAsOneOrNull() == false) }
        val key = id ?: Uuid.random().toString()
        if (id == null) database.musicQueries.insertArtist(key, name)
        else check(catalog.renameArtist(name, id).value == 1L)
        catalog.saveArtistProfile(key, aliases.joinToString("\n"), draft.bio.trim(), draft.avatar, source)
        key
    }

    private fun active(id: String) = requireNotNull(catalog.albumIdentity(id).executeAsOneOrNull()).also {
        check(it.trashed_at == null)
    }

    override suspend fun saveAlbum(id: String?, draft: AlbumDraft): String = write {
        val title = draft.title.trim()
        val edition = draft.edition.trim()
        require(validReleaseLabel(title) && (edition.isEmpty() || validReleaseLabel(edition)))
        validateRating(draft.rating)
        require(catalog.artistName(draft.artistId).executeAsOneOrNull() != null)
        val key = id ?: Uuid.random().toString()
        if (id == null) database.musicQueries.insertAlbum(key, draft.artistId, title)
        else {
            if (active(id).artist_id != draft.artistId) {
                check(!catalog.artistConflict(id, draft.artistId).executeAsOne())
                catalog.correctPrimaryArtists(draft.artistId, id)
            }
            check(catalog.renameAlbum(draft.artistId, title, id).value == 1L)
        }
        catalog.saveAlbumProfile(key, edition, draft.rating?.toLong(), if (draft.favorite) 1L else 0L, draft.review.trim())
        key
    }

    private fun timestamp(trashed: Boolean) = if (trashed) Clock.System.now().toEpochMilliseconds() else null

    override suspend fun setAlbumTrashed(id: String, trashed: Boolean) = write {
        catalog.pinAlbum(id)
        check(catalog.setAlbumTrash(timestamp(trashed), id).value == 1L)
    }

    override suspend fun saveAlbumListen(albumId: String, id: String?, date: LocalDate, note: String): String = write {
        require(isValidEventDate(date))
        active(albumId)
        catalog.pinAlbum(albumId)
        val key = id ?: Uuid.random().toString()
        if (id == null) catalog.addAlbumListen(key, albumId, date.toString(), note.trim())
        else check(catalog.editAlbumListen(date.toString(), note.trim(), id, albumId).value == 1L)
        key
    }

    override suspend fun setAlbumListenTrashed(id: String, trashed: Boolean) = write {
        check(catalog.setAlbumListenTrash(timestamp(trashed), id).value == 1L)
    }
}

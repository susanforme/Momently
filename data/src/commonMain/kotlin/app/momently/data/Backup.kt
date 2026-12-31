package app.momently.data

import app.momently.data.vault.JournalMerge
import app.momently.data.vault.suggestedWorkMatches
import app.momently.db.MomentlyDatabase
import app.momently.media.FileMergePlan
import app.momently.media.FileMergeReview
import app.momently.media.MatchPolicy
import app.momently.media.BackupSummary
import app.momently.media.EpisodeCandidate
import app.momently.media.GameFact
import app.momently.media.GameAchievementSet
import app.momently.media.GameFactOrigin
import app.momently.media.GameHolding
import app.momently.media.GameRelationType
import app.momently.media.GamePage
import app.momently.media.GameStatus
import app.momently.media.GameStore
import app.momently.media.GameOwnership
import app.momently.media.ImportChangedException
import app.momently.media.ImportConflict
import app.momently.media.ImportEntry
import app.momently.media.ImportReview
import app.momently.media.LibraryBackup
import app.momently.media.LibraryNotEmptyException
import app.momently.media.MAX_BACKUP_BYTES
import app.momently.media.MediaKind
import app.momently.media.MediaRef
import app.momently.media.VaultChange
import app.momently.media.VaultChanged
import app.momently.media.VaultConflict
import app.momently.media.VaultRecovery
import app.momently.media.isValidEventDate
import app.momently.media.validCustomGameTitle
import app.momently.media.validMusicDetails
import app.momently.media.MAX_MUSIC_CREDITS
import app.momently.media.validReleaseLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Instant

private const val MAX_VERSION_BYTES = 64 * 1024 * 1024
private const val FORMAT = "Momently"
private const val JOURNAL_VERSION = 1
private const val ARTWORK_VERSION = 2

// Events are civil dates without offsets. A valid day in UTC+14 can be two dates ahead of UTC-12.
internal fun latestBackupDate(now: Instant): LocalDate = now.toLocalDateTime(TimeZone.of("+14:00")).date

internal class SqlLibraryBackup(
    internal val database: MomentlyDatabase,
    internal val files: ArtworkFiles,
    private val home: app.momently.data.vault.VaultHome,
) : LibraryBackup {
    override val protection = app.momently.data.vault.BackupCipher
    override val vault by lazy { app.momently.data.vault.JournalVault(this, home) }

    private val queries = database.backupQueries
    override suspend fun exportSpreadsheetRows() = database.spreadsheetRows()
    override suspend fun exportCsv(): String = database.exportCsvSummary()

    override suspend fun exportEntries() = SqlLibraryManagement(database).entries.first()

    override suspend fun exportJson(includeArtwork: Boolean) = export(includeArtwork, null)

    override suspend fun exportSelection(refs: Set<MediaRef>, includeArtwork: Boolean): String {
        require(refs.isNotEmpty())
        return export(includeArtwork, refs.toSet())
    }

    internal suspend fun exportVersion(artwork: Boolean): String = export(artwork, null, MAX_VERSION_BYTES)

    internal fun cleanJournal(text: String): String {
        val value = decode(text, MAX_VERSION_BYTES)
        require(value.version == JOURNAL_VERSION && value.artwork == null)
        return Json.encodeToString(Snapshot.serializer(), value)
    }

    internal fun validateVersion(json: String, artwork: Boolean) {
        val snapshot = decode(json, MAX_VERSION_BYTES)
        require((snapshot.artwork != null) == artwork)
        // The archive preserves exact payload bytes. Refuse legacy device-only rows
        // or a noncanonical document instead of copying data that restore would drop.
        require(Json.encodeToString(Snapshot.serializer(), snapshot) == json)
    }

    internal suspend fun reviewVersion(json: String): ImportReview = review(json, MAX_VERSION_BYTES)

    internal suspend fun reviewPersonalFields(json: String): VaultRecovery {
        val historical = decode(json, MAX_VERSION_BYTES).personalValues()
        val expected = exportVersion(false)
        val local = decode(expected, MAX_VERSION_BYTES)
        val differences = mutableListOf<VaultConflict>()
        local.recoverValues(historical, differences)
        val keys = differences.mapTo(mutableSetOf()) { it.key }
        return VaultRecovery(differences.toList()) { selection ->
            val chosen = selection.toSet()
            require(chosen.isNotEmpty() && keys.containsAll(chosen))
            withContext(Dispatchers.IO) {
                val restored = local.recoverValues(historical, selected = chosen)
                try {
                    applyMerged(expected, Json.encodeToString(Snapshot.serializer(), restored))
                } catch (_: ImportChangedException) {
                    throw VaultChanged()
                }
            }
        }
    }

    private suspend fun export(
        includeArtwork: Boolean,
        refs: Set<MediaRef>?,
        maxBytes: Int = MAX_BACKUP_BYTES,
    ) = withContext(Dispatchers.IO) {
        val all = if (includeArtwork) {
            artworkWrites.withLock { snapshot(true, refs, maxBytes) }
        } else snapshot(false, refs, maxBytes)
        val snapshot = if (refs == null) all else all.selection(refs)
        snapshot.validate()
        Json.encodeToString(Snapshot.serializer(), snapshot).also { it.checkSize(maxBytes) }
    }

    internal fun archiveRecords(refs: Set<MediaRef>?, artwork: Boolean): String {
        val journal = readSnapshot(false, null, MAX_VERSION_BYTES)
        val selected = if (refs == null) journal else journal.selection(refs)
        val records = selected.copy(
            version = ARTWORK_VERSION, steamApps = if (artwork) emptyList() else selected.steamApps,
            artwork = if (artwork) database.portableArtwork(files, refs, MAX_VERSION_BYTES, embedFiles = false)
                else PortableArtwork(emptyList(), emptyList()),
        ).withGameMetadata(database)
        records.validate()
        return Json.encodeToString(Snapshot.serializer(), records).also { it.checkSize(MAX_VERSION_BYTES) }
    }

    internal fun inspectArchive(records: String, manifest: CompleteManifest): BackupSummary {
        val value = decode(records, MAX_VERSION_BYTES)
        val artwork = requireNotNull(value.artwork)
        require(value.version == ARTWORK_VERSION && artwork.covers.none { it.original != null })
        val owners = value.previewEntries(emptyMap()).mapTo(mutableSetOf()) { it.ref }
        val sessions = value.sessions.associate { it.id to it.gameId }
        val existing = artwork.covers.mapTo(mutableSetOf()) { Triple(it.kind, it.owner, it.role) }
        manifest.covers.forEach {
            require(it.ref() in owners && existing.add(Triple(it.kind, it.owner, it.role)))
        }
        manifest.screenshots.forEach {
            require(MediaRef(MediaKind.GAME, it.draft.gameId) in owners)
            require(it.draft.sessionId == null || sessions[it.draft.sessionId] == it.draft.gameId)
        }
        return value.summary(isEmpty()).copy(originals = manifest.screenshots.size + manifest.covers.size, omitted = manifest.omitted.size)
    }

    internal fun restoreArchive(records: String, importFiles: (MutableList<String>) -> Unit) {
        restoreChecked(decode(records, MAX_VERSION_BYTES), importFiles)
    }

    private fun snapshot(includeArtwork: Boolean, refs: Set<MediaRef>?, maxBytes: Int): Snapshot =
        database.transactionWithResult {
            readSnapshot(includeArtwork, refs, maxBytes).withGameMetadata(database)
        }

    private fun readSnapshot(includeArtwork: Boolean, refs: Set<MediaRef>?, maxBytes: Int): Snapshot =
        with(queries) {
            val holdings = database.holdingsByGame()
            val origins = database.originsByGame()
            Snapshot(
                format = FORMAT,
                version = if (includeArtwork) ARTWORK_VERSION else JOURNAL_VERSION,
                artwork = if (includeArtwork) database.portableArtwork(files, refs, maxBytes) else null,
                movies = backupMovies(::MovieRow).executeAsList(),
                movieDetails = backupMovieDetails(::MovieInfoRow).executeAsList(),
                movieEditions = backupMovieEditions(::EditionRow).executeAsList(),
                movieWatches = backupMovieWatches(::MovieWatchRow).executeAsList(),
                workAliases = database.workIdentityQueries.workAliases(::WorkAliasRow).executeAsList(),
                workIdentities = database.workIdentityQueries.workIdentities(::WorkIdentityRow).executeAsList()
                    .filterNot { it.provider == "STEAM" },
                gameAliases = database.journalGamesQueries.gameAliases(::GameAliasRow).executeAsList(),
                // Full artwork archives already carry the validated Steam reference.
                steamApps = if (includeArtwork) emptyList()
                    else database.journalGamesQueries.steamApps(::SteamAppRow).executeAsList(),
                games = backupGames(::GameRow).executeAsList().map { row ->
                    row.copy(holdings = holdings[row.id].orEmpty(), origins = origins[row.id].orEmpty().filter(row::owns))
                },
                relations = database.gameRelationsQueries.backupGameRelations(::GameLinkRow).executeAsList(),
                sessions = backupSessions(::SessionRow).executeAsList(),
                series = backupSeries(::SeriesRow).executeAsList(),
                seasons = backupSeasons(::SeasonRow).executeAsList(),
                seasonDetails = backupSeasonDetails(::SeasonInfoRow).executeAsList(),
                episodeDetails = backupEpisodeDetails(::EpisodeInfoRow).executeAsList(),
                episodeMappings = backupMappings().executeAsList()
                    .groupBy { it.series_id to it.candidate }.map { (key, rows) ->
                        val candidate = Json.decodeFromString(EpisodeCandidate.serializer(), key.second)
                        MappingRow(key.first, candidate, rows.map { it.episode_id })
                    },
                episodeSources = backupEpisodeSources(::EpisodeSourceRow).executeAsList(),
                episodes = backupEpisodes(::EpisodeRow).executeAsList(),
                episodeWatches = backupEpisodeWatches(::EpisodeWatchRow).executeAsList(),
                artists = backupArtists(::ArtistRow).executeAsList(),
                artistProfiles = backupArtistProfiles(::ArtistProfileRow).executeAsList(),
                albumProfiles = backupAlbumProfiles(::AlbumProfileRow).executeAsList(),
                albumListens = backupAlbumListens(::AlbumListenRow).executeAsList(),
                albums = backupAlbums(::AlbumRow).executeAsList(),
                songs = backupSongs(::SongRow).executeAsList(),
                musicDetails = database.musicDetailsQueries.backupMusicDetails(::MusicInfoRow).executeAsList(),
                credits = database.musicDetailsQueries.backupMusicCredits(::CreditRow).executeAsList(),
                releases = database.musicReleasesQueries.backupMusicReleases(::ReleaseRow).executeAsList(),
                tracks = backupTracks(::TrackRow).executeAsList(),
                listens = backupListens(::ListenRow).executeAsList(),
                trash = database.managementQueries.backupTrash(::TrashRow).executeAsList(),
                tags = database.managementQueries.backupTags(::TagRow).executeAsList(),
            )
        }

    override suspend fun applyMerged(expected: String, merged: String): Unit = withContext(Dispatchers.IO) {
        expected.checkSize(MAX_VERSION_BYTES)
        val target = decode(merged, MAX_VERSION_BYTES)
        require(target.version == JOURNAL_VERSION && target.artwork == null)
        database.transaction {
            // Compare the exact journal reviewed, including insertion order and trash.
            val current = readSnapshot(false, null, MAX_VERSION_BYTES)
            if (Json.encodeToString(Snapshot.serializer(), current.withGameMetadata(database)) != expected) {
                throw ImportChangedException()
            }
            val records = target.withoutGameMetadata()
            if (current != records) insert(database.applyUpdates(current, records))
            database.restoreGameMetadata(target)
        }
    }

    override suspend fun preview(json: String): BackupSummary = withContext(Dispatchers.IO) {
        decode(json).summary(isEmpty())
    }

    override suspend fun restore(json: String): BackupSummary = withContext(Dispatchers.IO) {
        val snapshot = decode(json)
        artworkWrites.withLock { restoreChecked(snapshot) }
    }

    override suspend fun review(json: String): ImportReview = review(json, MAX_BACKUP_BYTES, allowMerge = true)

    private suspend fun review(json: String, maxBytes: Int, allowMerge: Boolean = false): ImportReview =
        withContext(Dispatchers.IO) {
            val source = decode(json, maxBytes)
            database.transactionWithResult { reviewSnapshot(source, allowMerge) }
        }

    private suspend fun planMerge(source: Snapshot, policy: MatchPolicy): FileMergePlan = withContext(Dispatchers.IO) {
        val expected = exportVersion(false)
        // Portable backups keep Steam links with the artwork. The journal carries only their app IDs.
        val journal = source.withoutGameMetadata().copy(
            version = JOURNAL_VERSION, artwork = null,
            steamApps = source.steamLinks().map { (game, app) -> SteamAppRow(game, app) },
        )
        journal.validate()
        val incoming = Json.encodeToString(Snapshot.serializer(), journal)
        val pairs = suggestedWorkMatches(expected, incoming, policy)
        FileMergePlan(pairs) { chosen ->
            withContext(Dispatchers.IO) {
                if (exportVersion(false) != expected) throw ImportChangedException()
                val merge = JournalMerge(expected, incoming, null, chosen)
                val keys = merge.conflicts.map { it.key }.toSet()
                val changes = merge.changes.filter { it.incoming }.ifEmpty {
                    // With identical records, adopting a second device ID is the only local change.
                    // In the shared namespace it appears as an outbound alias of our primary ID.
                    if (keys.isEmpty() && merge.changes.any { it.field == "workAliases" || it.field == "gameAliases" }) {
                        val before = decode(expected, MAX_VERSION_BYTES)
                        val after = decode(merge.result(emptySet()).second, MAX_VERSION_BYTES)
                        val titles = before.previewEntries(emptyMap()).associate { it.ref to it.title }
                        val aliases = after.workAliases - before.workAliases.toSet()
                        val games = after.gameAliases - before.gameAliases.toSet()
                        aliases.map {
                            val ref = MediaRef(MediaKind.valueOf(it.kind), it.mediaId)
                            VaultChange(titles.getValue(ref), "workAliases", ref.id, it.alias, true)
                        } + games.map {
                            val ref = MediaRef(MediaKind.GAME, it.gameId)
                            VaultChange(titles.getValue(ref), "gameAliases", ref.id, it.alias, true)
                        }
                    } else emptyList()
                }
                FileMergeReview(changes, merge.conflicts.toList()) { decisions ->
                    val choices = decisions.toMap()
                    require(choices.keys == keys)
                    withContext(Dispatchers.IO) {
                        val target = merge.result(choices.filterValues { it }.keys).second
                        val summary = decode(target, MAX_VERSION_BYTES).summary(true)
                        applyMerged(expected, target)
                        summary
                    }
                }
            }
        }
    }

    private fun reviewSnapshot(source: Snapshot, allowMerge: Boolean = false): ImportReview {
        val conflicts = mutableMapOf<MediaRef, ImportConflict>()
        val append = !isEmpty()
        val delta = if (append) source.additions(database, conflicts) else source
        val entries = source.previewEntries(conflicts)

        fun verify() {
            if (append == isEmpty() || (append && source.additions(database) != delta)) {
                throw ImportChangedException()
            }
        }

        return ImportReview(
            summary = delta.summary(!append || delta.count > 0),
            skipped = if (append) source.count - delta.count else null,
            entries = entries,
            merge = if (append && allowMerge) ({ policy -> planMerge(source, policy) }) else null,
            select = { refs ->
                val picked = refs.toSet()
                require(picked.isNotEmpty() && entries.count { it.ref in picked && it.conflict == null } == picked.size)
                withContext(Dispatchers.IO) {
                    database.transactionWithResult {
                        verify()
                        // Resolve artist and album mappings again for just the reviewed subset.
                        reviewSnapshot(source.selection(picked))
                    }
                }
            },
        ) {
            withContext(Dispatchers.IO) {
                artworkWrites.withLock {
                    restoreChecked(delta) {
                        if (append && delta.count == 0) throw ImportChangedException()
                        verify()
                    }
                }
            }
        }
    }

    private fun restoreChecked(
        snapshot: Snapshot,
        importFiles: (MutableList<String>) -> Unit = {},
        revalidate: () -> Unit = { if (!isEmpty()) throw LibraryNotEmptyException() },
    ): BackupSummary {
        val staged = mutableListOf<String>()
        try {
            database.transaction {
                // A successful preview never authorizes overwriting intervening changes.
                revalidate()
                insert(snapshot)
                database.restoreGameMetadata(snapshot)
                snapshot.artwork?.restore(database, files, staged)
                importFiles(staged)
            }
        } catch (failure: Throwable) {
            staged.forEach { files.remove(true, it) }
            throw failure
        }
        return snapshot.summary(true)
    }

    private fun isEmpty() = queries.storedRows().executeAsOne() == 0L

    private fun decode(json: String, maxBytes: Int = MAX_BACKUP_BYTES): Snapshot {
        json.checkSize(maxBytes)
        // Decode legacy rows only to recognize older documents. They never reach preview,
        // change comparison, imports or the local table holding the original device's values.
        return Json.decodeFromString(Snapshot.serializer(), json)
            .copy(customFields = emptyList()).also { it.validate() }
    }

    private fun String.checkSize(maxBytes: Int) {
        require(length <= maxBytes && encodeToByteArray().size <= maxBytes)
    }

    private fun insert(snapshot: Snapshot) = with(database) {
        snapshot.movies.forEach {
            libraryQueries.insertMovie(it.id, it.title, it.year)
            backupQueries.restoreMovieRecord(it.id, it.rating, it.favorite, it.seenWithoutHistory, it.positionTicks)
        }
        snapshot.movieDetails.forEach {
            movieDetailsQueries.saveDetails(
                it.movieId, it.originalTitle, it.premiereDate, it.genres, it.synopsis, it.directors, it.cast, it.review,
            )
        }
        snapshot.movieEditions.forEach {
            movieEditionsQueries.addEdition(it.id, it.movieId, it.name, it.runtimeMinutes, null, null, null)
            movieEditionsQueries.movePosition(it.positionTicks, it.id, it.movieId)
        }
        snapshot.movieWatches.forEach {
            backupQueries.restoreMovieWatch(it.id, it.movieId, it.date, it.note, it.trashedAt)
            if (it.editionId != null) backupQueries.restoreEditionAssignment(it.id, it.editionId)
        }
        snapshot.games.forEach {
            gamesQueries.insertGame(
                it.title, it.platform, it.edition, it.status, it.priorMinutes, it.rating, it.favorite, it.notes,
                it.developer, it.publisher, it.genre, it.releaseDate, it.startedOn, it.completedOn, it.device, it.ownership,
                it.customTitle, it.id,
            )
            it.holdings.forEach { holding -> insertHolding(it.id, holding) }
            it.origins.forEach { origin -> saveFactOrigin(it.id, origin) }
        }
        snapshot.relations.forEach { gameRelationsQueries.insertGameRelation(it.sourceId, it.targetId, it.type) }
        snapshot.gameAliases.forEach { journalGamesQueries.saveAlias(it.gameId, it.alias) }
        snapshot.steamApps.forEach { app ->
            val page = requireNotNull(GamePage.Steam.resolve(app.appId))
            enrichmentQueries.saveLink("GAME", app.gameId, page.provider.name, page.externalId, page.title,
                page.description, page.language, page.sourceUrl, null)
        }
        snapshot.sessions.forEach {
            backupQueries.restoreSession(it.id, it.gameId, it.date, it.minutes, it.trashedAt, it.note, it.startedAt)
        }
        snapshot.series.forEach {
            seriesQueries.insertSeries(it.id, it.title)
            backupQueries.restoreSeriesRecord(it.id, it.rating, it.favorite, it.note)
        }
        snapshot.seasons.forEach { backupQueries.restoreSeason(it.id, it.seriesId, it.number) }
        snapshot.episodes.forEach {
            backupQueries.restoreEpisode(it.id, it.seasonId, it.number, it.progressMinutes, it.seenWithoutHistory)
        }
        snapshot.seasonDetails.forEach { episodeDetailsQueries.saveSeasonTotal(it.seasonId, it.expectedEpisodes) }
        snapshot.episodeDetails.forEach { episodeDetailsQueries.saveEpisodeInfo(it.episodeId, it.title, it.airedOn) }
        snapshot.episodeSources.forEach {
            episodeSourcesQueries.insertEpisodeSource(it.episodeId, it.showId, it.externalId)
        }
        snapshot.episodeMappings.forEach { row ->
            val candidate = row.candidate
            val key = candidate.key
            val encoded = Json.encodeToString(EpisodeCandidate.serializer(), candidate)
            row.episodeIds.forEach { target ->
                episodeMappingQueries.link(row.seriesId, key.source, key.scope, key.order.name, key.id, target,
                    candidate.facts.title, candidate.facts.original, encoded)
            }
        }
        snapshot.episodeWatches.forEach {
            backupQueries.restoreEpisodeWatch(it.id, it.episodeId, it.date, it.note, it.trashedAt)
        }
        snapshot.artists.forEach { musicQueries.insertArtist(it.id, it.name) }
        snapshot.albums.forEach { musicQueries.insertAlbum(it.id, it.artistId, it.title) }
        snapshot.songs.forEach {
            musicQueries.insertSong(it.id, it.artistId, it.title)
            backupQueries.restoreSongRecord(it.id, it.rating, it.favorite, it.note)
        }
        snapshot.musicDetails.forEach { musicDetailsQueries.insertMusicDetails(it.songId, it.genre, it.disc) }
        snapshot.credits.forEach { musicDetailsQueries.insertMusicCredit(it.songId, it.artistId, it.order) }
        snapshot.artistProfiles.forEach {
            musicCatalogQueries.saveArtistProfile(it.artistId, it.aliases, it.bio, it.avatar, it.source)
        }
        snapshot.albumProfiles.forEach {
            musicCatalogQueries.saveAlbumProfile(it.albumId, it.edition, it.rating, it.favorite, it.review)
            musicCatalogQueries.setAlbumTrash(it.trashedAt, it.albumId)
        }
        snapshot.albumListens.forEach {
            backupQueries.restoreAlbumListen(it.id, it.albumId, it.date, it.note, it.trashedAt)
        }
        snapshot.tracks.forEach { musicQueries.insertTrack(it.songId, it.albumId, it.position) }
        snapshot.releases.forEach {
            musicReleasesQueries.insertMusicRelease(it.songId, it.albumId, it.disc, it.position)
        }
        snapshot.listens.forEach { backupQueries.restoreListen(it.id, it.songId, it.date, it.note, it.trashedAt) }
        snapshot.trash.forEach { managementQueries.trash(it.kind, it.mediaId, it.trashedAt) }
        snapshot.workAliases.forEach { workIdentityQueries.saveWorkAlias(it.kind, it.mediaId, it.alias) }
        snapshot.workIdentities.forEach {
            workIdentityQueries.saveWorkIdentity(it.kind, it.mediaId, it.provider, it.externalId)
        }
        snapshot.tags.forEach { managementQueries.addTag(it.kind, it.mediaId, it.tag) }
    }
}

// Durable identities can only be appended or edited. Omission is never a deletion instruction.
// Seasons and catalog episode identities are immutable in the journal.
private fun <T : Any> List<T>.newRows(
    current: List<T>,
    id: (T) -> String,
    update: (T, T) -> Unit = { _, _ -> throw IllegalArgumentException("Journal identity changed") },
): List<T> {
    val existing = current.associateByTo(mutableMapOf(), id)
    val additions = filter { row ->
        val old = existing.remove(id(row))
        if (old != null && old != row) update(old, row)
        old == null
    }
    require(existing.isEmpty()) { "Journal identity missing" }
    return additions
}

// Only optional values and relationships may be removed. Remove changed pairs before
// inserting their replacements, e.g. a swapped track/secondary release or guest order.
private fun <T> List<T>.newValues(current: List<T>, remove: (T) -> Unit): List<T> {
    val existing = current.toMutableSet()
    val additions = filterNot { existing.remove(it) }
    existing.forEach(remove)
    return additions
}

/** Update in place to retain local sequence numbers, artwork, private metadata and server bindings. */
private fun MomentlyDatabase.applyUpdates(old: Snapshot, target: Snapshot): Snapshot = with(target) {
    // An existing song can move to a newly added artist. Satisfy its FK before updating it.
    artists.newRows(old.artists, ArtistRow::id) { _, row ->
        require(artistProfiles.any { it.artistId == row.id })
        musicCatalogQueries.renameArtist(row.name, row.id)
    }.forEach { musicQueries.insertArtist(it.id, it.name) }
    val existingFilms = old.movies.mapTo(mutableSetOf()) { it.id }
    val newEditions = movieEditions.newRows(old.movieEditions, EditionRow::id) { prev, row ->
        require(prev.movieId == row.movieId)
        backupQueries.mergeEdition(row.name, row.runtimeMinutes, row.positionTicks, row.id, row.movieId)
    }
    newEditions.filter { it.movieId in existingFilms }.forEach {
        movieEditionsQueries.addEdition(it.id, it.movieId, it.name, it.runtimeMinutes, null, null, null)
        movieEditionsQueries.movePosition(it.positionTicks, it.id, it.movieId)
    }
    val changedArtists = mutableListOf<ArtistProfileRow>()
    copy(
        movieEditions = newEditions.filterNot { it.movieId in existingFilms },
        movies = movies.newRows(old.movies, MovieRow::id) { _, row ->
            libraryQueries.updateMovie(row.title, row.year, row.id)
            mergeQueries.mergeMovieRecord(row.rating, row.favorite, row.seenWithoutHistory, row.positionTicks, row.id)
        },
        movieDetails = movieDetails.newValues(old.movieDetails) { movieDetailsQueries.clearDetails(it.movieId) },
        movieWatches = movieWatches.newRows(old.movieWatches, MovieWatchRow::id) { prev, row ->
            require(prev.movieId == row.movieId)
            mergeQueries.mergeMovieWatch(row.date, row.note, row.trashedAt, row.id)
            if (prev.editionId != row.editionId) {
                movieEditionsQueries.unassignWatch(row.id)
                if (row.editionId != null) backupQueries.restoreEditionAssignment(row.id, row.editionId)
            }
        },
        games = games.newRows(old.games, GameRow::id) { previous, row ->
            if (previous.holdings != row.holdings) {
                gameHoldingsQueries.removeHoldings(row.id)
                row.holdings.forEach { insertHolding(row.id, it) }
            }
            if (previous.origins != row.origins) {
                gameCatalogQueries.removeFactOrigins(row.id)
                row.origins.forEach { saveFactOrigin(row.id, it) }
            }
            gamesQueries.editGame(
                row.title, row.platform, row.edition, row.status, row.priorMinutes, row.rating, row.favorite, row.notes,
                row.developer, row.publisher, row.genre, row.releaseDate, row.startedOn, row.completedOn, row.device, row.ownership,
                row.customTitle, row.id,
            )
        },
        workAliases = workAliases.newRows(old.workAliases, { it.kind + "/" + it.alias }),
        workIdentities = workIdentities.newValues(old.workIdentities) {
            enrichmentQueries.deleteLink(it.kind, it.mediaId, it.provider)
            workIdentityQueries.forgetIdentity(it.kind, it.mediaId, it.provider)
        },
        gameAliases = gameAliases.newRows(old.gameAliases, GameAliasRow::alias),
        steamApps = steamApps.newValues(old.steamApps) {
            enrichmentQueries.deleteLink("GAME", it.gameId, GamePage.Steam.provider.name)
            workIdentityQueries.forgetIdentity("GAME", it.gameId, "STEAM")
        },
        sessions = sessions.newRows(old.sessions, SessionRow::id) { prev, row ->
            require(prev.gameId == row.gameId)
            mergeQueries.mergeSession(row.date, row.minutes, row.note, row.trashedAt, row.startedAt, row.id)
        },
        relations = relations.newValues(old.relations) {
            gameRelationsQueries.deleteGameRelation(it.sourceId, it.targetId, it.type)
        },
        series = series.newRows(old.series, SeriesRow::id) { _, row ->
            seriesQueries.renameSeries(row.title, row.id)
            mergeQueries.mergeSeriesRecord(row.rating, row.favorite, row.note, row.id)
        },
        seasons = seasons.newRows(old.seasons, SeasonRow::id),
        episodes = episodes.newRows(old.episodes, EpisodeRow::id) { prev, row ->
            require(prev.seasonId == row.seasonId && prev.number == row.number)
            mergeQueries.mergeEpisode(row.progressMinutes, row.seenWithoutHistory, row.id)
        },
        seasonDetails = seasonDetails.newValues(old.seasonDetails) { episodeDetailsQueries.clearSeasonTotal(it.seasonId) },
        episodeDetails = episodeDetails.newValues(old.episodeDetails) { episodeDetailsQueries.clearEpisodeInfo(it.episodeId) },
        episodeMappings = episodeMappings.newValues(old.episodeMappings) { row ->
            val key = row.candidate.key
            episodeMappingQueries.forget(row.seriesId, key.source, key.scope, key.order.name, key.id)
        },
        episodeSources = episodeSources.newRows(old.episodeSources, EpisodeSourceRow::episodeId),
        episodeWatches = episodeWatches.newRows(old.episodeWatches, EpisodeWatchRow::id) { prev, row ->
            require(prev.episodeId == row.episodeId)
            mergeQueries.mergeEpisodeWatch(row.date, row.note, row.trashedAt, row.id)
        },
        artists = emptyList(),
        albums = albums.newRows(old.albums, AlbumRow::id) { _, row ->
            require(albumProfiles.any { it.albumId == row.id })
            musicCatalogQueries.renameAlbum(row.artistId, row.title, row.id)
        },
        artistProfiles = artistProfiles.newRows(old.artistProfiles, ArtistProfileRow::artistId) { _, row ->
            changedArtists += row
        } + changedArtists,
        albumProfiles = albumProfiles.newRows(old.albumProfiles, AlbumProfileRow::albumId) { _, row ->
            musicCatalogQueries.saveAlbumProfile(row.albumId, row.edition, row.rating, row.favorite, row.review)
            musicCatalogQueries.setAlbumTrash(row.trashedAt, row.albumId)
        },
        albumListens = albumListens.newRows(old.albumListens, AlbumListenRow::id) { prev, row ->
            require(prev.albumId == row.albumId)
            backupQueries.mergeAlbumListen(row.date, row.note, row.trashedAt, row.id)
        },
        songs = songs.newRows(old.songs, SongRow::id) { _, row ->
            musicQueries.editSong(row.artistId, row.title, row.id)
            mergeQueries.mergeSongRecord(row.rating, row.favorite, row.note, row.id)
        },
        tracks = tracks.newValues(old.tracks) { musicQueries.removeTrack(it.songId) },
        releases = releases.newValues(old.releases) {
            musicReleasesQueries.removeMusicRelease(it.songId, it.albumId, it.disc ?: 0L, it.position ?: 0L)
        },
        musicDetails = musicDetails.newValues(old.musicDetails) { musicDetailsQueries.deleteMusicDetails(it.songId) },
        credits = credits.newValues(old.credits) { mergeQueries.removeMergedCredit(it.songId, it.artistId) },
        listens = listens.newRows(old.listens, ListenRow::id) { prev, row ->
            require(prev.songId == row.songId)
            mergeQueries.mergeListen(row.date, row.note, row.trashedAt, row.id)
        },
        trash = trash.newValues(old.trash) { managementQueries.restore(it.kind, it.mediaId) },
        tags = tags.newValues(old.tags) { managementQueries.removeTag(it.kind, it.mediaId, it.tag) },
    )
}

private data class PersonalValues(
    val rating: Long?, val favorite: Long, val note: String, val customTitle: String = "",
)

// Restrict historical recovery to stable identities and personal fields. Never carry
// external metadata, ownership, image bytes or a second device's sync state into the patch.
private fun Snapshot.personalValues(): Map<MediaRef, PersonalValues> = buildMap {
    val reviews = movieDetails.associate { it.movieId to it.review }
    for (row in movies) put(MediaRef(MediaKind.MOVIE, row.id),
        PersonalValues(row.rating, row.favorite, reviews[row.id].orEmpty()))
    for (row in games) put(MediaRef(MediaKind.GAME, row.id), PersonalValues(row.rating, row.favorite, row.notes, row.customTitle))
    for (row in series) put(MediaRef(MediaKind.SERIES, row.id), PersonalValues(row.rating, row.favorite, row.note))
    for (row in songs) put(MediaRef(MediaKind.MUSIC, row.id), PersonalValues(row.rating, row.favorite, row.note))
    for (row in trash) remove(MediaRef(MediaKind.valueOf(row.kind), row.mediaId))
}

private fun Snapshot.recoverValues(
    historical: Map<MediaRef, PersonalValues>,
    differences: MutableList<VaultConflict>? = null,
    selected: Set<String> = emptySet(),
): Snapshot {
    val current = personalValues()
    val details = movieDetails.associateByTo(linkedMapOf()) { it.movieId }
    fun values(kind: MediaKind, id: String, title: String, noteField: String): PersonalValues? {
        val ref = MediaRef(kind, id)
        val local = current[ref] ?: return null
        val old = historical[ref] ?: return null
        fun <T> choose(name: String, now: T, then: T, text: (T) -> String?): T {
            if (now == then) return now
            val key = "${kind.name}/$name/$id"
            differences?.add(VaultConflict(key, title, name, text(now), text(then), kind))
            return if (key in selected) then else now
        }
        return PersonalValues(
            choose("rating", local.rating, old.rating) { it?.let { value -> (value / 2.0).toString() } },
            choose("favorite", local.favorite, old.favorite) { it.toString() },
            choose(noteField, local.note, old.note) { it },
            choose("customTitle", local.customTitle, old.customTitle) { it },
        )
    }
    val films = movies.map { row ->
        val fields = values(MediaKind.MOVIE, row.id, row.title, "review") ?: return@map row
        val blank = MovieInfoRow(row.id, "", null, "", "", "", "", "")
        val info = details[row.id] ?: blank
        if (info.review != fields.note) {
            val restored = info.copy(review = fields.note)
            if (restored == blank) details.remove(row.id) else details[row.id] = restored
        }
        row.copy(rating = fields.rating, favorite = fields.favorite)
    }
    return copy(
        movies = films, movieDetails = details.values.toList(),
        games = games.map { row ->
            val fields = values(MediaKind.GAME, row.id, row.displayTitle, "notes") ?: return@map row
            row.copy(rating = fields.rating, favorite = fields.favorite, notes = fields.note, customTitle = fields.customTitle)
        },
        series = series.map { row ->
            val fields = values(MediaKind.SERIES, row.id, row.title, "note") ?: return@map row
            row.copy(rating = fields.rating, favorite = fields.favorite, note = fields.note)
        },
        songs = songs.map { row ->
            val fields = values(MediaKind.MUSIC, row.id, row.title, "note") ?: return@map row
            row.copy(rating = fields.rating, favorite = fields.favorite, note = fields.note)
        },
    )
}

@Serializable
private data class Snapshot(
    val format: String,
    val version: Int,
    val movies: List<MovieRow>,
    val movieDetails: List<MovieInfoRow> = emptyList(),
    val movieWatches: List<MovieWatchRow>,
    val movieEditions: List<EditionRow> = emptyList(),
    val games: List<GameRow>,
    val workAliases: List<WorkAliasRow> = emptyList(),
    val workIdentities: List<WorkIdentityRow> = emptyList(),
    val gameAliases: List<GameAliasRow> = emptyList(),
    val steamApps: List<SteamAppRow> = emptyList(),
    val sessions: List<SessionRow>,
    val relations: List<GameLinkRow> = emptyList(),
    val series: List<SeriesRow>,
    val seasons: List<SeasonRow>,
    val episodes: List<EpisodeRow>,
    val seasonDetails: List<SeasonInfoRow> = emptyList(),
    val episodeDetails: List<EpisodeInfoRow> = emptyList(),
    val episodeSources: List<EpisodeSourceRow> = emptyList(),
    val episodeMappings: List<MappingRow> = emptyList(),
    val episodeWatches: List<EpisodeWatchRow>,
    val artists: List<ArtistRow>,
    val albums: List<AlbumRow>,
    val artistProfiles: List<ArtistProfileRow> = emptyList(),
    val albumProfiles: List<AlbumProfileRow> = emptyList(),
    val albumListens: List<AlbumListenRow> = emptyList(),
    val songs: List<SongRow>,
    val tracks: List<TrackRow>,
    val releases: List<ReleaseRow> = emptyList(),
    val musicDetails: List<MusicInfoRow> = emptyList(),
    val credits: List<CreditRow> = emptyList(),
    val listens: List<ListenRow>,
    val trash: List<TrashRow> = emptyList(),
    val customFields: List<FieldRow> = emptyList(),
    val tags: List<TagRow> = emptyList(),
    val artwork: PortableArtwork? = null,
) {
    val count: Int get() = movies.size + games.size + series.size + songs.size

    fun summary(canRestore: Boolean) = BackupSummary(
        movies.size, games.size, series.size, songs.size,
        movieWatches.size + sessions.size + episodeWatches.size + listens.size + albumListens.size,
        canRestore,
        artwork?.covers?.count { it.original != null } ?: 0,
        workIdentities.size + steamLinks().size,
        artwork?.covers?.any { it.original != null && it.sha256 == null } == true,
        artistProfiles.size, albumProfiles.size,
    )

    private fun validateMusic(songIds: Set<String>, artistIds: Set<String>) {
        val names = artists.associate { it.id to it.name }
        val albumsById = albums.associate { it.id to it.title }
        val primaryAlbums = tracks.associate { it.songId to albumsById.getValue(it.albumId) }
        musicDetails.requireUnique { it.songId }
        musicDetails.forEach {
            require(it.songId in songIds && (it.disc == null || it.disc in 1L..Int.MAX_VALUE))
        }
        val details = musicDetails.associateBy { it.songId }
        credits.forEach { require(it.songId in songIds && it.artistId in artistIds) }
        val creditsBySong = credits.groupBy { it.songId }
        songs.forEach { song ->
            val guests = creditsBySong[song.id].orEmpty().sortedBy { it.order }.mapIndexed { index, credit ->
                require(credit.order == index + 1L)
                names.getValue(credit.artistId)
            }
            val info = details[song.id]
            require(validMusicDetails(
                names.getValue(song.artistId), primaryAlbums[song.id].orEmpty(), info?.genre.orEmpty(), info?.disc?.toInt(), guests,
            ))
        }
    }

    fun validate() {
        require(format == FORMAT && (version == JOURNAL_VERSION || version == ARTWORK_VERSION))
        require(version != ARTWORK_VERSION || artwork != null)
        val latest = latestBackupDate(Clock.System.now())
        fun validateDate(text: String) {
            val date = LocalDate.parse(text)
            require(date.toString() == text && isValidEventDate(date, latest))
        }
        fun validateRecord(title: String, rating: Long?, favorite: Long) {
            require(title.isNotBlank() && (rating == null || rating in 0L..20L) && favorite in 0L..1L)
        }
        val movieIds = movies.ids { it.id }
        movies.forEach {
            validateRecord(it.title, it.rating, it.favorite)
            require(it.year == null || it.year in 1L..9999L)
            require(it.seenWithoutHistory in 0L..1L && it.positionTicks >= 0)
        }
        val releaseYears = movies.associate { it.id to it.year }
        movieDetails.requireUnique { it.movieId }
        movieDetails.forEach {
            require(it.movieId in movieIds)
            it.premiereDate?.let { text ->
                val date = LocalDate.parse(text)
                require(date.toString() == text && date.year.toLong() == releaseYears[it.movieId])
            }
        }
        movieEditions.ids { it.id }
        movieEditions.requireUnique { it.movieId to it.name.lowercase() }
        val editions = movieEditions.associate { it.id to it.movieId }
        movieEditions.forEach {
            require(it.movieId in movieIds && it.positionTicks >= 0)
            require(it.name.isNotBlank() && it.name.length <= 128 && it.name.none(Char::isISOControl))
            require(it.runtimeMinutes == null || it.runtimeMinutes in 1L..10080L)
        }
        movieWatches.ids { it.id }
        movieWatches.forEach {
            require(it.trashedAt == null || it.trashedAt > 0)
            require(it.movieId in movieIds && (it.editionId == null || editions[it.editionId] == it.movieId))
            it.date?.let(::validateDate)
        }

        val gameIds = games.ids { it.id }
        games.flatMap { it.holdings }.requireUnique { it.item.key }
        games.flatMap { it.clientProgress }.requireUnique { it.identity }
        games.forEach { game ->
            game.clientProgress.forEach { it.validate() }
            require(game.clientProgress.count { it.platform == PlatformSource.SWITCH } <= 1)
        }
        gameAliases.ids { it.alias }
        gameAliases.forEach { require(it.alias !in gameIds && it.gameId in gameIds) }
        require(steamApps.isEmpty() || artwork?.links.isNullOrEmpty())
        steamApps.requireUnique { it.gameId }
        steamApps.forEach {
            require(it.gameId in gameIds && GamePage.Steam.resolve(it.appId)?.externalId == it.appId)
        }
        val steamLinks = steamLinks()
        val names = mutableMapOf<Pair<String, String>, String>()
        games.forEach {
            if (it.steamAchievements.isNotEmpty()) {
                val appId = requireNotNull(it.steamAppId(steamLinks[it.id]))
                it.steamAchievements.requireUnique(GameAchievementSet::accountId)
                for (set in it.steamAchievements) {
                    require(set.appId == appId)
                    set.validateIcons()
                }
            }
            if (it.steamTitles.isNotEmpty()) {
                val appId = requireNotNull(it.steamAppId(steamLinks[it.id]))
                it.steamTitles.requireUnique(SteamNameRow::language)
                for (row in it.steamTitles) {
                    require(row.appId == appId)
                    val title = SteamTitle(row.appId, row.language, row.name)
                    val prior = names.put(title.appId to title.language, title.name)
                    require(prior == null || prior == title.name)
                }
            }
            it.origins.requireUnique(GameFactOrigin::field)
            require(it.origins.all(it::owns))
            require(it.holdings.distinctBy { h -> h.item.store to h.item.externalId }.size <= 1)
            require(it.customTitle == it.customTitle.trim() && validCustomGameTitle(it.customTitle))
            validateRecord(it.title, it.rating, it.favorite)
            it.releaseDate?.let { text ->
                val release = LocalDate.parse(text)
                require(release.year in 1..9999 && release.toString() == text)
            }
            it.startedOn?.let(::validateDate)
            it.completedOn?.let(::validateDate)
            require(it.startedOn == null || it.completedOn == null || it.startedOn <= it.completedOn)
            it.ownership?.let { name -> GameOwnership.valueOf(name) }
            require(it.priorMinutes in 0L..Int.MAX_VALUE)
            // Device merges can remap a store entry to an existing local UUID.
            require(it.status == MANUAL_BACKLOG || GameStatus.entries.any { status -> status.name == it.status })
        }
        relations.requireUnique { minOf(it.sourceId, it.targetId) to maxOf(it.sourceId, it.targetId) }
        relations.forEach {
            require(it.sourceId in gameIds && it.targetId in gameIds && it.sourceId != it.targetId)
            GameRelationType.valueOf(it.type)
        }
        sessions.ids { it.id }
        sessions.forEach {
            require(it.trashedAt == null || it.trashedAt > 0)
            it.startedAt?.let { time -> LocalTime.parse(time) }
            require(it.gameId in gameIds && it.minutes in 1L..Int.MAX_VALUE)
            validateDate(it.date)
        }

        val seriesIds = series.ids { it.id }
        series.forEach { validateRecord(it.title, it.rating, it.favorite) }
        val seasonIds = seasons.ids { it.id }
        seasons.requireUnique { it.seriesId to it.number }
        seasons.forEach { require(it.seriesId in seriesIds && it.number in 0L..Int.MAX_VALUE) }
        val episodeIds = episodes.ids { it.id }
        episodes.requireUnique { it.seasonId to it.number }
        episodes.forEach {
            require(it.seenWithoutHistory in 0L..1L)
            require(it.seasonId in seasonIds && it.number in 1L..Int.MAX_VALUE && it.progressMinutes in 0L..Int.MAX_VALUE)
        }
        seasonDetails.requireUnique { it.seasonId }
        seasonDetails.forEach { require(it.seasonId in seasonIds && it.expectedEpisodes in 1L..Int.MAX_VALUE) }
        episodeDetails.requireUnique { it.episodeId }
        episodeDetails.forEach {
            require(it.episodeId in episodeIds && it.title == it.title.trim() && (it.title.isNotEmpty() || it.airedOn != null))
            it.airedOn?.let { text ->
                val date = LocalDate.parse(text)
                require(date.toString() == text && date.year in 1..9999)
            }
        }
        episodeSources.requireUnique { it.episodeId }
        val seriesBySeason = seasons.associate { it.id to it.seriesId }
        val seriesByEpisode = episodes.associate { it.id to seriesBySeason.getValue(it.seasonId) }
        episodeSources.forEach {
            require(it.episodeId in episodeIds)
            for (id in listOf(it.showId, it.externalId)) {
                require(id.toLongOrNull()?.takeIf { n -> n > 0 }?.toString() == id)
            }
        }
        episodeSources.requireUnique { seriesByEpisode.getValue(it.episodeId) to it.externalId }
        episodeMappings.requireUnique { it.seriesId to it.candidate.key }
        episodeMappings.forEach { row ->
            require(row.candidate.key.source == "TVMAZE")
            require(row.episodeIds.isNotEmpty() && row.episodeIds.distinct().size == row.episodeIds.size)
            require(row.episodeIds.all { seriesByEpisode[it] == row.seriesId })
        }
        episodeWatches.ids { it.id }
        episodeWatches.forEach {
            require(it.trashedAt == null || it.trashedAt > 0)
            require(it.episodeId in episodeIds)
            it.date?.let(::validateDate)
        }

        val artistIds = artists.ids { it.id }
        val profiledArtists = artistProfiles.ids { it.artistId }
        val profiledAlbums = albumProfiles.ids { it.albumId }
        artists.filterNot { it.id in profiledArtists }.requireUnique { it.name }
        artists.forEach { require(it.name.isNotBlank()) }
        val albumIds = albums.ids { it.id }
        albums.filterNot { it.id in profiledAlbums }.requireUnique { it.artistId to it.title }
        albums.forEach { require(it.artistId in artistIds && it.title.isNotBlank()) }
        val songIds = songs.ids { it.id }
        require(artists.isEmpty() || songs.isNotEmpty() || artistProfiles.isNotEmpty() || albumProfiles.isNotEmpty())
        artistProfiles.forEach {
            require(it.artistId in artistIds && (it.avatar == null || it.avatar in songIds))
            require(it.source.isEmpty() || it.source.matches(Regex("[A-Za-z0-9_.:-]{1,256}")))
            val aliases = if (it.aliases.isEmpty()) emptyList() else it.aliases.lines()
            require(aliases.size <= MAX_MUSIC_CREDITS && aliases.all(::validReleaseLabel))
            require(aliases.distinct().size == aliases.size)
        }
        albumProfiles.forEach {
            require(it.albumId in albumIds && (it.edition.isEmpty() || validReleaseLabel(it.edition)))
            require(it.rating == null || it.rating in 0L..20L)
            require(it.favorite in 0L..1L && (it.trashedAt == null || it.trashedAt > 0))
        }
        albumListens.ids { it.id }
        albumListens.forEach {
            require(it.albumId in profiledAlbums && (it.trashedAt == null || it.trashedAt > 0))
            validateDate(it.date)
        }
        songs.forEach {
            require(it.artistId in artistIds)
            validateRecord(it.title, it.rating, it.favorite)
        }
        val artistByAlbum = albums.associate { it.id to it.artistId }
        val artistBySong = songs.associate { it.id to it.artistId }
        tracks.requireUnique { it.songId }
        tracks.forEach {
            require(it.songId in songIds && artistByAlbum[it.albumId] == artistBySong[it.songId])
            require(it.position == null || it.position in 1L..Int.MAX_VALUE)
        }
        val primaryBySong = tracks.associate { it.songId to it.albumId }
        releases.requireUnique { it.songId to it.albumId }
        releases.forEach {
            require(it.songId in songIds && it.albumId in artistByAlbum && primaryBySong[it.songId] != it.albumId)
            require(it.disc == null || it.disc in 1L..Int.MAX_VALUE)
            require(it.position == null || it.position in 1L..Int.MAX_VALUE)
        }
        validateMusic(songIds, artistIds)
        listens.ids { it.id }
        listens.forEach {
            require(it.trashedAt == null || it.trashedAt > 0)
            require(it.songId in songIds)
            validateDate(it.date)
        }
        val owners = mapOf("MOVIE" to movieIds, "GAME" to gameIds, "SERIES" to seriesIds, "MUSIC" to songIds)
        workAliases.requireUnique { it.kind to it.alias }
        workAliases.forEach {
            require(it.kind != "GAME" && it.mediaId in owners[it.kind].orEmpty())
            require(it.alias.isNotBlank() && '\u0000' !in it.alias && it.alias !in owners.getValue(it.kind))
        }
        val slots = workIdentities.requireUnique { it.slot }
        val ids = workIdentities.associate { it.slot to it.externalId }
        workIdentities.forEach {
            require(it.mediaId in owners[it.kind].orEmpty() && it.provider != "STEAM")
            it.validate()
        }
        artwork?.links?.forEach {
            val slot = Triple(it.kind, it.owner, it.provider)
            require(it.provider == "STEAM" || slot in slots && ids[slot] == it.id)
        }
        val claims = mutableSetOf<ScopedIdentity>()
        forEachIdentity { _, claim -> require(claims.add(claim)) }
        artwork?.validate(owners, requireDigest = version == ARTWORK_VERSION)
        trash.requireUnique { it.kind to it.mediaId }
        trash.forEach { require(it.mediaId in owners[it.kind].orEmpty() && it.trashedAt > 0) }
        tags.requireUnique { it }
        tags.forEach { require(it.mediaId in owners[it.kind].orEmpty() && checkedTag(it.tag) == it.tag) }
    }
}

private fun Snapshot.forEachIdentity(includeHoldings: Boolean = false, visit: (String, ScopedIdentity) -> Unit) {
    val editions = games.associateBy { it.id }
    val roles = relations.filter { it.type != "OTHER_PLATFORM" }.groupBy({ it.sourceId }, { it.type })
    fun claim(kind: String, owner: String, provider: String, id: String) {
        val game = if (kind == "GAME") editions.getValue(owner) else null
        visit(owner, scopedIdentity(kind, provider, id, game?.platform, game?.edition, roles[game?.id]?.roleKey()))
    }
    workIdentities.forEach { claim(it.kind, it.mediaId, it.provider, it.externalId) }
    val pages = steamLinks()
    pages.forEach { (owner, id) -> claim("GAME", owner, "STEAM", id) }
    if (includeHoldings) for (game in games) {
        if (game.id !in pages) game.steamAppId(null)?.let { claim("GAME", game.id, "STEAM", it) }
    }
}

private fun Snapshot.steamLinks(): Map<String, String> =
    artwork?.links?.takeIf { it.isNotEmpty() }?.filter { it.kind == "GAME" && it.provider == GamePage.Steam.provider.name }
        ?.associate { it.owner to it.id } ?: steamApps.associate { it.gameId to it.appId }

// Only export names with a single unambiguous owner in this file. A lookup started
// from an abandoned draft may have already saved names in the same database.
private fun Snapshot.withGameMetadata(db: MomentlyDatabase): Snapshot {
    if (games.isEmpty()) return this
    val names = db.steamTitlesQueries.allSteamTitles(::SteamNameRow).executeAsList().groupBy { it.appId }
    val sets = db.steamAchievementsQueries.allSets().executeAsList().groupBy { it.game_id }
    val progress = db.clientProgressQueries.allRecords().executeAsList().groupBy { it.game_id }
    if (names.isEmpty() && sets.isEmpty() && progress.isEmpty()) return this
    val links = steamLinks()
    return copy(games = games.map { game ->
        val entry = game.copy(clientProgress = progress[game.id].orEmpty().map { decodeProgress(it.payload) })
        val id = game.steamAppId(links[game.id]) ?: return@map entry
        val achievements = sets[game.id].orEmpty().filter { it.app_id == id }.map {
            db.achievementSet(game.id, it.account, id, it.language, it.checked_at)
        }
        entry.copy(steamTitles = names[id].orEmpty(), steamAchievements = achievements)
    })
}

private fun Snapshot.withoutGameMetadata(): Snapshot {
    if (games.none { it.steamTitles.isNotEmpty() || it.steamAchievements.isNotEmpty() || it.clientProgress.isNotEmpty() }) return this
    return copy(games = games.map { it.copy(steamTitles = emptyList(), steamAchievements = emptyList(), clientProgress = emptyList()) })
}

private fun MomentlyDatabase.restoreGameMetadata(snapshot: Snapshot) {
    val records = clientProgressQueries.allRecords().executeAsList().associateBy { it.identity }
    for (game in snapshot.games) {
        for (item in game.clientProgress) {
            val prior = records[item.identity]
            if (prior == null) writeProgress(game.id, item)
            else require(prior.game_id == game.id)
        }
        if (game.steamAchievements.isEmpty()) continue
        val local = steamAchievementsQueries.setsForGame(game.id).executeAsList()
        for (set in game.steamAchievements) {
            if (local.none { it.account == set.accountId && it.app_id == set.appId }) {
                saveAchievements(game.id, null, set)
            }
        }
    }
    if (snapshot.games.none { it.steamTitles.isNotEmpty() }) return
    val saved = steamTitlesQueries.allSteamTitles().executeAsList().mapTo(mutableSetOf()) { it.app_id to it.language }
    for (game in snapshot.games) {
        for (title in game.steamTitles) {
            if (saved.add(title.appId to title.language)) {
                steamTitlesQueries.saveSteamTitle(title.appId, title.language, title.name)
            }
        }
    }
}

// Import an entire entry or skip it, including its trash markers, metadata and child events.
private fun Snapshot.additions(
    db: MomentlyDatabase,
    conflicts: MutableMap<MediaRef, ImportConflict>? = null,
): Snapshot {
    val keys = db.importKeysQueries.localKeys { kind, id -> kind to id }.executeAsList().toHashSet()
    db.journalGamesQueries.gameAliases().executeAsList().forEach { keys += "GAME" to it.alias_id }
    db.workIdentityQueries.workAliases().executeAsList().forEach { keys += it.media_kind to it.alias_id }
    val skipped = mutableSetOf<Pair<String, String>>()
    val claims = db.workIdentityQueries.scopedIdentities(::scopedIdentity).executeAsList().toHashSet()
    forEachIdentity(includeHoldings = true) { owner, claim -> if (claim in claims) skipped += claim.kind to owner }
    gameAliases.forEach { if ("GAME" to it.alias in keys) skipped += "GAME" to it.gameId }
    workAliases.forEach { if (it.kind to it.alias in keys) skipped += it.kind to it.mediaId }
    if (conflicts != null) {
        fun markExisting(kind: MediaKind, id: String) {
            if (kind.name to id in keys || kind.name to id in skipped) conflicts[MediaRef(kind, id)] = ImportConflict.ENTRY
        }
        movies.forEach { markExisting(MediaKind.MOVIE, it.id) }
        games.forEach { markExisting(MediaKind.GAME, it.id) }
        series.forEach { markExisting(MediaKind.SERIES, it.id) }
        songs.forEach { markExisting(MediaKind.MUSIC, it.id) }
    }
    fun newEntry(kind: String, id: String) = (kind to id) !in keys && (kind to id) !in skipped

    val localCuts = db.backupQueries.backupMovieEditions().executeAsList().mapTo(mutableSetOf()) { it.id }
    movieEditions.forEach { if (it.id in localCuts) skipped += "MOVIE" to it.movieId }
    movieWatches.forEach { if ("viewing" to it.id in keys) skipped += "MOVIE" to it.movieId }
    if (games.any { it.clientProgress.isNotEmpty() }) {
        val progress = db.clientProgressQueries.allRecords().executeAsList().mapTo(mutableSetOf()) { it.identity }
        games.forEach { if (it.clientProgress.any { record -> record.identity in progress }) skipped += "GAME" to it.id }
    }
    val owned = db.holdingsByGame().values.flatten().mapTo(mutableSetOf()) { it.item.key }
    games.forEach { if (it.holdings.any { h -> h.item.key in owned }) skipped += "GAME" to it.id }
    sessions.forEach { if ("session" to it.id in keys) skipped += "GAME" to it.gameId }
    listens.forEach { if ("listen" to it.id in keys) skipped += "MUSIC" to it.songId }
    val shows = seasons.associate { it.id to it.seriesId }
    val parents = episodes.associate { it.id to shows.getValue(it.seasonId) }
    seasons.forEach { if ("season" to it.id in keys) skipped += "SERIES" to it.seriesId }
    episodes.forEach { if ("episode" to it.id in keys) skipped += "SERIES" to parents.getValue(it.id) }
    episodeWatches.forEach { if ("watch" to it.id in keys) skipped += "SERIES" to parents.getValue(it.episodeId) }

    if (conflicts != null) skipped.forEach { (kind, id) ->
        conflicts.getOrPut(MediaRef(MediaKind.valueOf(kind), id)) { ImportConflict.CHILD }
    }

    // Resolve unique names only after checking for conflicting stable IDs.
    val localArtists = db.backupQueries.backupArtists(::ArtistRow).executeAsList()
    val localAlbums = db.backupQueries.backupAlbums(::AlbumRow).executeAsList()
    val profiledArtists = artistProfiles.mapTo(mutableSetOf()) { it.artistId }
    val profiledAlbums = albumProfiles.mapTo(mutableSetOf()) { it.albumId }
    val localProfiles = db.backupQueries.backupArtistProfiles().executeAsList().mapTo(mutableSetOf()) { it.artist_id }
    val localEditions = db.backupQueries.backupAlbumProfiles().executeAsList().mapTo(mutableSetOf()) { it.album_id }
    val artistIds = localArtists.filterNot { it.id in localProfiles }.associate { it.name to it.id }
    val artistNames = localArtists.associate { it.id to it.name }
    val albumIds = localAlbums.filterNot { it.id in localEditions }.associate { (it.artistId to it.title) to it.id }
    val albumRows = localAlbums.associateBy { it.id }
    val artistsById = artists.associateBy { it.id }
    val albumsById = albums.associateBy { it.id }
    val trackBySong = tracks.associateBy { it.songId }
    val addArtists = mutableMapOf<String, ArtistRow>()
    val addAlbums = mutableMapOf<String, AlbumRow>()
    val addTracks = mutableListOf<TrackRow>()
    val creditsBySong = credits.groupBy { it.songId }
    val addCredits = mutableListOf<CreditRow>()
    val addSongs = mutableListOf<SongRow>()
    val releasesBySong = releases.groupBy { it.songId }
    val addReleases = mutableListOf<ReleaseRow>()

    fun mappedArtist(id: String): String = if (id in profiledArtists || id in artistNames) id
        else artistIds[artistsById.getValue(id).name] ?: id
    fun mappedAlbum(id: String): AlbumRow {
        val original = albumsById.getValue(id)
        return original.copy(artistId = mappedArtist(original.artistId))
    }
    fun artistConflict(id: String) = id in artistNames && artistNames[id] != artistsById.getValue(id).name
    fun albumConflict(id: String) = artistConflict(albumsById.getValue(id).artistId) ||
        (id in albumRows && albumRows[id] != mappedAlbum(id))

    // Resolve every reference before staging any parent, so a skipped song never leaves an empty album.
    fun stageArtist(original: String): String {
        val id = mappedArtist(original)
        if (id !in artistNames) addArtists[id] = artistsById.getValue(original)
        return id
    }
    fun stageAlbum(original: String): String {
        val album = mappedAlbum(original)
        stageArtist(albumsById.getValue(original).artistId)
        val id = if (original in profiledAlbums || original in albumRows) original
            else albumIds[album.artistId to album.title] ?: original
        if (id !in albumRows) addAlbums[id] = album
        return id
    }
    for (song in songs) {
        if (!newEntry("MUSIC", song.id)) continue
        val track = trackBySong[song.id]
        val guests = creditsBySong[song.id].orEmpty()
        val other = releasesBySong[song.id].orEmpty()
        if (artistConflict(song.artistId) || guests.any { artistConflict(it.artistId) } ||
            (track != null && albumConflict(track.albumId)) || other.any { albumConflict(it.albumId) }
        ) {
            conflicts?.set(MediaRef(MediaKind.MUSIC, song.id), ImportConflict.MUSIC_IDENTITY)
            skipped += "MUSIC" to song.id
            continue
        }
        addSongs += song.copy(artistId = stageArtist(song.artistId))
        guests.forEach { addCredits += it.copy(artistId = stageArtist(it.artistId)) }
        if (track != null) addTracks += track.copy(albumId = stageAlbum(track.albumId))
        other.forEach { addReleases += it.copy(albumId = stageAlbum(it.albumId)) }
    }
    val addedSongs = addSongs.mapTo(mutableSetOf()) { it.id }
    val catalog = albumProfiles.filter { it.albumId in addAlbums }
    val addedAlbums = catalog.mapTo(mutableSetOf()) { it.albumId }
    val events = albumListens.filter { it.albumId in addedAlbums }
    val localEvents = db.backupQueries.backupAlbumListens().executeAsList().mapTo(mutableSetOf()) { it.id }
    require(events.none { it.id in localEvents })
    return filtered(::newEntry).copy(
        artistProfiles = artistProfiles.filter { it.artistId in addArtists }.map { it.forSongs(addedSongs) },
        albumProfiles = catalog, albumListens = events,
        songs = addSongs, tracks = addTracks, artists = addArtists.values.toList(), albums = addAlbums.values.toList(),
        releases = addReleases, credits = addCredits,
    )
}

private fun Snapshot.previewEntries(conflicts: Map<MediaRef, ImportConflict>): List<ImportEntry> {
    val removed = trash.mapTo(mutableSetOf()) { MediaRef(MediaKind.valueOf(it.kind), it.mediaId) }
    val artistNames = artists.associate { it.id to it.name }
    fun row(kind: MediaKind, id: String, title: String, detail: String = ""): ImportEntry {
        val ref = MediaRef(kind, id)
        return ImportEntry(ref, title, detail, ref in removed, conflicts[ref])
    }
    return buildList(count) {
        movies.forEach { add(row(MediaKind.MOVIE, it.id, it.title, it.year?.toString().orEmpty())) }
        games.forEach { add(row(MediaKind.GAME, it.id, it.displayTitle,
            listOf(it.platform, it.edition).filter(String::isNotBlank).joinToString(" · "))) }
        series.forEach { add(row(MediaKind.SERIES, it.id, it.title)) }
        songs.forEach { add(row(MediaKind.MUSIC, it.id, it.title, artistNames.getValue(it.artistId))) }
    }.sortedBy { it.conflict == null }
}

// Never carry unrelated artist names, albums, inactive events or private fields into a partial file.
private fun Snapshot.selection(refs: Set<MediaRef>): Snapshot {
    fun selected(kind: String, id: String) = MediaRef(MediaKind.valueOf(kind), id) in refs
    val chosen = songs.filter { selected("MUSIC", it.id) }
    val songIds = chosen.mapTo(mutableSetOf()) { it.id }
    val primary = tracks.filter { it.songId in songIds }
    val other = releases.filter { it.songId in songIds }
    val guests = credits.filter { it.songId in songIds }
    val albumIds = primary.mapTo(mutableSetOf()) { it.albumId }
    other.mapTo(albumIds) { it.albumId }
    val selectedAlbums = albums.filter { it.id in albumIds }
    val artistIds = chosen.mapTo(mutableSetOf()) { it.artistId }
    selectedAlbums.mapTo(artistIds) { it.artistId }
    guests.mapTo(artistIds) { it.artistId }
    return filtered(::selected).copy(
        artistProfiles = artistProfiles.filter { it.artistId in artistIds }.map { it.forSongs(songIds) },
        albumProfiles = albumProfiles.filter { it.albumId in albumIds },
        albumListens = albumListens.filter { it.albumId in albumIds },
        songs = chosen, artists = artists.filter { it.id in artistIds }, albums = selectedAlbums,
        tracks = primary, releases = other, credits = guests,
    ).also { check(it.count == refs.size) }
}

private fun Snapshot.filtered(include: (String, String) -> Boolean): Snapshot {
    val shows = seasons.associate { it.id to it.seriesId }
    val parents = episodes.associate { it.id to shows.getValue(it.seasonId) }
    return copy(
        movies = movies.filter { include("MOVIE", it.id) },
        movieDetails = movieDetails.filter { include("MOVIE", it.movieId) },
        movieEditions = movieEditions.filter { include("MOVIE", it.movieId) },
        movieWatches = movieWatches.filter { include("MOVIE", it.movieId) },
        games = games.filter { include("GAME", it.id) },
        workAliases = workAliases.filter { include(it.kind, it.mediaId) },
        workIdentities = workIdentities.filter { include(it.kind, it.mediaId) },
        gameAliases = gameAliases.filter { include("GAME", it.gameId) },
        steamApps = steamApps.filter { include("GAME", it.gameId) },
        relations = relations.filter { include("GAME", it.sourceId) && include("GAME", it.targetId) },
        sessions = sessions.filter { include("GAME", it.gameId) },
        series = series.filter { include("SERIES", it.id) },
        seasons = seasons.filter { include("SERIES", it.seriesId) },
        episodes = episodes.filter { include("SERIES", parents.getValue(it.id)) },
        seasonDetails = seasonDetails.filter { include("SERIES", shows.getValue(it.seasonId)) },
        episodeDetails = episodeDetails.filter { include("SERIES", parents.getValue(it.episodeId)) },
        episodeMappings = episodeMappings.filter { include("SERIES", it.seriesId) },
        episodeSources = episodeSources.filter { include("SERIES", parents.getValue(it.episodeId)) },
        episodeWatches = episodeWatches.filter { include("SERIES", parents.getValue(it.episodeId)) },
        musicDetails = musicDetails.filter { include("MUSIC", it.songId) },
        listens = listens.filter { include("MUSIC", it.songId) },
        tags = tags.filter { include(it.kind, it.mediaId) },
        trash = trash.filter { include(it.kind, it.mediaId) },
        artwork = artwork?.copy(
            links = artwork.links.filter { include(it.kind, it.owner) },
            covers = artwork.covers.filter { include(it.kind, it.owner) },
        ),
    )
}

private inline fun <T> List<T>.ids(key: (T) -> String): Set<String> =
    requireUnique(key).also { ids -> require(ids.none { it.isBlank() || '\u0000' in it }) }

private inline fun <T, K> List<T>.requireUnique(key: (T) -> K): Set<K> =
    mapTo(mutableSetOf(), key).also { require(it.size == size) }

@Serializable
private data class MovieRow(
    val id: String, val title: String, val year: Long?, val rating: Long?, val favorite: Long,
    val seenWithoutHistory: Long = 0,
    val positionTicks: Long = 0,
)

@Serializable
private data class MovieInfoRow(
    val movieId: String, val originalTitle: String, val premiereDate: String?, val genres: String,
    val synopsis: String, val directors: String, val cast: String, val review: String,
)

@Serializable
private data class MovieWatchRow(
    val id: String, val movieId: String, val date: String?, val note: String, val trashedAt: Long? = null,
    val editionId: String? = null,
)

@Serializable
private data class EditionRow(
    val id: String, val movieId: String, val name: String, val runtimeMinutes: Long?, val positionTicks: Long,
)

@Serializable
private data class GameRow(
    val id: String, val title: String, val platform: String, val edition: String, val status: String,
    val priorMinutes: Long, val rating: Long?, val favorite: Long, val notes: String,
    val developer: String = "", val publisher: String = "", val genre: String = "",
    val releaseDate: String? = null, val startedOn: String? = null, val completedOn: String? = null,
    val device: String = "", val ownership: String? = null, val customTitle: String = "",
    val holdings: List<GameHolding> = emptyList(),
    val origins: List<GameFactOrigin> = emptyList(),
    val steamTitles: List<SteamNameRow> = emptyList(),
    val steamAchievements: List<GameAchievementSet> = emptyList(),
    val clientProgress: List<PlatformSnapshot> = emptyList(),
) {
    val displayTitle: String get() = customTitle.ifBlank { title }

    fun steamAppId(link: String?): String? = buildSet {
        if (link != null) add(link)
        for (holding in holdings) {
            if (holding.item.store == GameStore.STEAM) add(holding.item.externalId)
        }
    }.singleOrNull()

    fun owns(origin: GameFactOrigin): Boolean = origin.value == when (origin.field) {
        GameFact.DEVELOPER -> developer
        GameFact.PUBLISHER -> publisher
        GameFact.GENRE -> genre
        GameFact.RELEASE -> releaseDate
        GameFact.PLATFORM -> platform
        GameFact.EDITION -> edition
        GameFact.OVERVIEW, GameFact.SCORE -> origin.value
    }
}

@Serializable
private data class GameLinkRow(val sourceId: String, val targetId: String, val type: String)

@Serializable
private data class GameAliasRow(val gameId: String, val alias: String)

@Serializable
private data class SteamAppRow(val gameId: String, val appId: String)

@Serializable
private data class SteamNameRow(val appId: String, val language: String, val name: String)

@Serializable
private data class SessionRow(
    val id: String, val gameId: String, val date: String, val minutes: Long,
    val trashedAt: Long? = null, val note: String = "", val startedAt: String? = null,
)

@Serializable
private data class SeriesRow(val id: String, val title: String, val rating: Long?, val favorite: Long, val note: String)

@Serializable
private data class SeasonRow(val id: String, val seriesId: String, val number: Long)

@Serializable
private data class SeasonInfoRow(val seasonId: String, val expectedEpisodes: Long)

@Serializable
private data class EpisodeInfoRow(val episodeId: String, val title: String, val airedOn: String?)

@Serializable
private data class EpisodeSourceRow(val episodeId: String, val showId: String, val externalId: String)

@Serializable
private data class EpisodeRow(
    val id: String, val seasonId: String, val number: Long, val progressMinutes: Long,
    val seenWithoutHistory: Long = 0,
)

@Serializable
private data class EpisodeWatchRow(val id: String, val episodeId: String, val date: String?, val note: String, val trashedAt: Long? = null)

@Serializable
private data class ArtistRow(val id: String, val name: String)

@Serializable
private data class AlbumRow(val id: String, val artistId: String, val title: String)

@Serializable
private data class SongRow(
    val id: String, val artistId: String, val title: String, val rating: Long?, val favorite: Long, val note: String,
)

@Serializable
private data class MusicInfoRow(val songId: String, val genre: String, val disc: Long?)

@Serializable
private data class CreditRow(val songId: String, val artistId: String, val order: Long)

@Serializable
private data class ReleaseRow(val songId: String, val albumId: String, val disc: Long?, val position: Long?)

@Serializable
private data class TrackRow(val songId: String, val albumId: String, val position: Long?)

@Serializable
private data class ListenRow(val id: String, val songId: String, val date: String, val note: String, val trashedAt: Long? = null)

@Serializable
private data class TrashRow(val kind: String, val mediaId: String, val trashedAt: Long)

@Serializable
private data class FieldRow(val kind: String, val mediaId: String, val name: String, val value: String)

@Serializable
private data class TagRow(val kind: String, val mediaId: String, val tag: String)

@Serializable
private data class ArtistProfileRow(
    val artistId: String, val aliases: String, val bio: String, val avatar: String?, val source: String,
) {
    fun forSongs(ids: Set<String>) = copy(avatar = avatar?.takeIf { it in ids })
}

@Serializable
private data class AlbumProfileRow(
    val albumId: String, val edition: String, val rating: Long?, val favorite: Long, val review: String, val trashedAt: Long?,
)

@Serializable
private data class AlbumListenRow(
    val id: String, val albumId: String, val date: String, val note: String, val trashedAt: Long?,
)

@Serializable
private data class MappingRow(val seriesId: String, val candidate: EpisodeCandidate, val episodeIds: List<String>)

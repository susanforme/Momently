package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.data.servers.serverBaseUrl
import app.momently.db.MomentlyDatabase
import app.momently.media.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.uuid.Uuid

private const val MINUTE_MS = 60_000L
private const val LEASE_MS = 2 * MINUTE_MS
private const val TICKS_PER_MINUTE = 600_000_000L

private fun requireCurrent(condition: Boolean) {
    if (!condition) throw ServerFailure(ServerError.STALE)
}

private fun Boolean.flag() = if (this) 1L else 0L

private data class ExternalKey(val kind: MediaKind, val provider: String, val id: String)

private val serverKey = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,127}")
private val credentialInTitle = Regex(
    """(?i)(?:[a-z]+://|(?:x-(?:emby|mediabrowser)-token|api[_-]?key|access[_-]?token|authorization|password|token)\s*[:=]|bearer\s+\S+)""",
)
private val imdbId = Regex("tt[0-9]{7,12}")
private val wikiId = Regex("Q[1-9][0-9]{0,17}")
private val numericId = Regex("[1-9][0-9]{0,17}")

private fun externalKey(kind: MediaKind, source: String, value: String): ExternalKey? {
    val provider = source.trim().lowercase()
    val id = value.trim()
    val valid = when (provider) {
        "imdb" -> imdbId.matches(id) && id.any { it in '1'..'9' }
        "wikidata" -> wikiId.matches(id)
        "tmdb", "tvdb" -> numericId.matches(id)
        "tvmaze" -> kind == MediaKind.SERIES && numericId.matches(id)
        else -> false
    }
    return if (valid) ExternalKey(kind, provider, id) else null
}

private fun RemoteItem.identities() = externalIds.mapNotNull { (key, value) -> externalKey(kind, key, value) }
    .groupBy { it.provider }.values.mapNotNull { it.distinct().singleOrNull() }

private fun RemoteItem.matchKeys(): List<ExternalKey> {
    val audio = track ?: return identities()
    return listOfNotNull(
        audio.recordingId?.let { ExternalKey(kind, "recording", it) },
        ExternalKey(kind, "track", listOf(audio.artist, audio.album, title).joinToString("\u001F")),
    )
}

private val whitespace = Regex("\\s+")
private fun String.titleKey() = trim().lowercase().replace(whitespace, " ")

private class LinkedIdentity(val ref: MediaRef, val title: String, val year: Int?) {
    val keys = mutableSetOf<ExternalKey>()

    fun conflicts(item: RemoteItem, incoming: List<ExternalKey>): Boolean {
        if (year != null && item.year != null && year != item.year) return true
        if (keys.any { prior -> incoming.any { it.provider == prior.provider && it.id != prior.id } }) return true
        // A reused server ID and a matching year alone cannot establish a renamed work.
        return title.titleKey() != item.title.titleKey() && incoming.none { it in keys }
    }
}

// Build one lightweight index per page to avoid a query for each item or episode.
private class ImportIndex(database: MomentlyDatabase, profileId: String, screens: Boolean) {
    val music by lazy(LazyThreadSafetyMode.NONE) { ServerMusic(database, profileId) }
    private val local = mutableMapOf<MediaRef, LocalMatch>()
    private val linked = mutableMapOf<MediaRef, LinkedIdentity>()
    private val linkedTargets = mutableSetOf<MediaRef>()
    private val evidence = mutableMapOf<MediaRef, MutableSet<ExternalKey>>()
    private val external = mutableMapOf<ExternalKey, MutableSet<MediaRef>>()
    private val titles = mutableMapOf<Pair<MediaKind, String>, MutableList<LocalMatch>>()

    init {
        if (screens) loadScreens(database, profileId)
    }

    private fun loadScreens(database: MomentlyDatabase, profileId: String) {
        val queries = database.serversQueries
        for (movie in queries.movieCandidates().executeAsList()) {
            add(MediaKind.MOVIE, LocalMatch(movie.id, movie.title, movie.release_year?.toInt()))
        }
        for (series in queries.seriesCandidates().executeAsList()) {
            add(MediaKind.SERIES, LocalMatch(series.id, series.title))
        }
        for (row in queries.serverLinks(profileId).executeAsList()) {
            val kind = MediaKind.valueOf(row.media_kind)
            val ref = MediaRef(kind, row.local_id)
            linked[MediaRef(kind, row.remote_id)] = LinkedIdentity(ref, row.title, row.release_year?.toInt())
            linkedTargets.add(ref)
        }
        for (row in queries.metadataIdentities().executeAsList()) {
            record(row.media_kind, row.media_id, row.provider, row.external_id)
        }
        for (row in queries.serverIdentities().executeAsList()) {
            record(row.media_kind, row.local_id, row.provider, row.external_id)
            if (row.profile_id == profileId) {
                val remote = MediaRef(MediaKind.valueOf(row.media_kind), row.remote_id)
                val key = externalKey(remote.kind, row.provider, row.external_id) ?: continue
                linked[remote]?.keys?.add(key)
            }
        }
    }

    private fun add(kind: MediaKind, candidate: LocalMatch) {
        local[MediaRef(kind, candidate.id)] = candidate
        titles.getOrPut(kind to candidate.title.titleKey()) { mutableListOf() }.add(candidate)
    }

    private fun record(kind: String, id: String, provider: String, externalId: String) {
        val ref = MediaRef(MediaKind.valueOf(kind), id)
        if (ref !in local) return
        val key = externalKey(ref.kind, provider, externalId) ?: return
        external.getOrPut(key) { mutableSetOf() }.add(ref)
        evidence.getOrPut(ref) { mutableSetOf() }.add(key)
    }

    fun contains(kind: MediaKind, match: LocalMatch) =
        if (kind == MediaKind.MUSIC) music.contains(match) else local[MediaRef(kind, match.id)] == match

    fun yearForSnapshot(item: RemoteItem) = item.year ?: linked[MediaRef(item.kind, item.id)]?.year

    fun match(item: RemoteItem): ImportMatch {
        if (item.kind == MediaKind.GAME) throw ServerFailure(ServerError.UNSUPPORTED)
        if (!serverKey.matches(item.id) || item.title.isBlank() || (item.year ?: 1) !in 1..9999 ||
            (item.positionTicks ?: 0L) < 0L
        ) throw ServerFailure(ServerError.RESPONSE)
        if (item.kind == MediaKind.MUSIC) return music.match(item)
        val keys = item.identities()
        linked[MediaRef(item.kind, item.id)]?.let { prior ->
            // A trashed owner reserves its binding until explicitly restored.
            val existing = local[prior.ref] ?: return ImportMatch(item, MatchKind.CONFLICT, emptyList())
            val match = if (prior.conflicts(item, keys)) MatchKind.CONFLICT else MatchKind.LINKED
            return ImportMatch(item, match, listOf(existing))
        }
        val refs = keys.flatMap { external[it].orEmpty() }.distinct()
        val exact = refs.mapNotNull { local[it] }
        val candidates = exact.ifEmpty {
            titles[item.kind to item.title.titleKey()].orEmpty()
                .filter { item.year == null || it.year == null || item.year == it.year }
        }.sortedBy { it.id }
        val match = when {
            candidates.isEmpty() -> MatchKind.NEW
            candidates.size > 1 -> MatchKind.AMBIGUOUS
            exact.isNotEmpty() -> {
                // IDs identify a work, not its cut. Never preselect another edition or conflicting evidence.
                val ref = refs.single()
                val conflict = evidence[ref].orEmpty().any { known ->
                    keys.any { it.provider == known.provider && it.id != known.id }
                }
                val year = exact.single().year
                if (ref in linkedTargets || conflict || year != null && item.year != null && item.year != year) {
                    MatchKind.SUGGESTED
                } else MatchKind.EXTERNAL
            }
            else -> MatchKind.SUGGESTED
        }
        return ImportMatch(item, match, candidates)
    }
}

internal interface ShelfPosterStore {
    fun shelfPosterLinks(ref: MediaRef): Flow<List<ShelfPosterLink>>
}

internal data class ShelfPosterLink(
    val profile: ServerProfile, val ref: MediaRef, val remoteId: String, val title: String, val year: Int?,
    val externalIds: Map<String, String> = emptyMap(),
) {
    fun matches(item: RemoteItem): Boolean {
        if (item.kind != ref.kind || item.id != remoteId || item.title != title) return false
        val prior = LinkedIdentity(ref, title, year)
        for ((provider, id) in externalIds) prior.keys.add(externalKey(ref.kind, provider, id) ?: return false)
        return !prior.conflicts(item, item.identities())
    }
}

internal class SqlServers(private val database: MomentlyDatabase, private val files: ArtworkFiles) : ServerStore, ShelfPosterStore {
    private val queries = database.serversQueries
    private val sync = database.syncQueries
    private val writes = Mutex()

    // Serializing competing confirmations lets the second writer recheck a committed snapshot.
    private suspend fun <T> write(block: () -> T): T = withContext(Dispatchers.IO) {
        writes.withLock { database.transactionWithResult { block() } }
    }

    private val accounts = queries.listProfiles { id, kind, name, baseUrl, serverId, userId, username ->
        ServerProfile(id, ServerKind.valueOf(kind), name, baseUrl, serverId, userId, username)
    }
    override val profiles = accounts.asFlow().mapToList(Dispatchers.IO)

    override suspend fun save(profile: ServerProfile): Unit = write {
        with(profile) {
            serverBaseUrl(kind, baseUrl)
            if (name.isBlank() || username.isBlank() || !listOf(id, userId, serverId).all(serverKey::matches)) {
                throw ServerFailure(ServerError.ACCOUNT)
            }
            val saved = accounts.executeAsList()
            val existing = saved.find { it.id == id }
            fun sameAccount(other: ServerProfile) = other.kind == kind && other.userId == userId && other.serverId == serverId
            if (saved.any { it.id != id && sameAccount(it) }) throw ServerFailure(ServerError.DUPLICATE)
            if (existing == null) {
                queries.insertProfile(id, kind.name, name, baseUrl, serverId, userId, username)
            } else {
                if (!sameAccount(existing)) throw ServerFailure(ServerError.ACCOUNT)
                queries.updateProfile(name, baseUrl, username, id)
            }
        }
    }

    private suspend fun retirePosters(profileId: String, binding: ServerBinding? = null, change: () -> Unit) {
        withContext(Dispatchers.IO) {
            // Lock order: artwork, then the short server transaction. No network or vault I/O.
            artworkWrites.withLock {
                val keys = write {
                    val art = database.enrichmentQueries
                    val removed = art.serverCovers(profileId).executeAsList().filter {
                        binding == null || (it.media_kind == binding.ref.kind.name &&
                            it.media_id == binding.ref.id && it.server_remote_id == binding.remoteId)
                    }
                    if (binding == null) art.removeServerCovers(profileId)
                    else art.removeBoundCover(profileId, binding.ref.kind.name, binding.remoteId, binding.ref.id)
                    change()
                    removed.mapNotNull { it.file_key }
                }
                keys.forEach { files.remove(false, it) }
            }
        }
    }

    override suspend fun clearPosters(profileId: String) = retirePosters(profileId) {}
    override suspend fun remove(profileId: String) = retirePosters(profileId) { queries.removeProfile(profileId) }

    private fun requireProfile(profileId: String) = requireCurrent(accounts.executeAsList().any { it.id == profileId })

    override suspend fun previewEvents(profile: ServerProfile, document: String) = withContext(Dispatchers.IO) {
        database.transactionWithResult {
            requireCurrent(profile in accounts.executeAsList())
            database.reviewHistory(profile, document)
        }
    }

    override suspend fun importEvents(profile: ServerProfile, review: HistoryPreview, selected: Set<String>) = write {
        requireCurrent(profile in accounts.executeAsList())
        database.writeHistory(profile, review, selected.toSet())
    }

    override suspend fun findLocal(kind: MediaKind, query: String): List<LocalMatch> = withContext(Dispatchers.IO) {
        val text = query.trim()
        if (text.isEmpty()) return@withContext emptyList()
        val pattern = "%" + text.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%"
        when (kind) {
            MediaKind.MOVIE -> queries.findLocalMovies(pattern) { id, title, year ->
                LocalMatch(id, title, year?.toInt())
            }.executeAsList()
            MediaKind.SERIES -> queries.findLocalSeries(pattern) { id, title -> LocalMatch(id, title) }.executeAsList()
            MediaKind.MUSIC -> database.trackMatches(pattern)
            else -> emptyList()
        }
    }

    override suspend fun preview(profileId: String, items: List<RemoteItem>) = withContext(Dispatchers.IO) {
        database.transactionWithResult {
            requireProfile(profileId)
            val index = ImportIndex(database, profileId, items.any { it.kind != MediaKind.MUSIC })
            val seen = mutableSetOf<MediaRef>()
            val rows = items.distinct().map {
                if (!seen.add(MediaRef(it.kind, it.id))) throw ServerFailure(ServerError.DUPLICATE)
                index.match(it)
            }
            // Separate server items sharing a work ID can be different cuts on the same page.
            val counts = rows.flatMap { it.item.matchKeys() }.groupingBy { it }.eachCount()
            rows.map { row ->
                if (row.match != MatchKind.LINKED && row.match != MatchKind.CONFLICT &&
                    row.item.matchKeys().any { counts.getValue(it) > 1 }
                ) {
                    row.copy(match = MatchKind.AMBIGUOUS)
                } else row
            }
        }
    }

    override suspend fun checkpoints(profileId: String) = withContext(Dispatchers.IO) {
        queries.listCheckpoints(profileId).executeAsList().associate {
            it.view_id to ImportCheckpoint(it.next_offset.toInt(), it.last_remote_id)
        }
    }

    override suspend fun apply(
        profileId: String,
        viewId: String,
        choices: List<ImportChoice>,
        checkpoint: ImportCheckpoint?,
        preserveCheckpoint: Boolean,
    ) = write {
        requireProfile(profileId)
        requireCurrent(serverKey.matches(viewId))
        if (checkpoint != null) {
            requireCurrent(checkpoint.nextOffset > 0 && serverKey.matches(checkpoint.lastRemoteId))
        }
        val index by lazy(LazyThreadSafetyMode.NONE) {
            ImportIndex(database, profileId, choices.any { it.item.kind != MediaKind.MUSIC })
        }
        var created = 0
        var linked = 0
        var refreshed = 0
        val seen = mutableSetOf<MediaRef>()
        for (choice in choices.distinct()) {
            val item = choice.item
            if (!seen.add(MediaRef(item.kind, item.id))) throw ServerFailure(ServerError.DUPLICATE)
            val match = index.match(item)
            requireCurrent(match.match != MatchKind.CONFLICT)
            // A sibling edition that forced manual review may have been omitted.
            val expected = choice.expected
            requireCurrent(expected == null || expected == match ||
                match.match != MatchKind.LINKED && expected == match.copy(match = MatchKind.AMBIGUOUS))
            val target = choice.localId
            val refresh = match.match == MatchKind.LINKED
            val manual = choice.manual
            if (manual != null) {
                requireCurrent(expected != null && !refresh && target == manual.id && index.contains(item.kind, manual))
                linked++
            } else if (target == null) {
                requireCurrent(!refresh)
                created++
            } else {
                requireCurrent(match.candidates.any { it.id == target })
                if (refresh) refreshed++ else linked++
            }
            if (item.kind == MediaKind.MUSIC) {
                index.music.save(viewId, item, target)
                continue
            }
            val remote = item.copy(year = index.yearForSnapshot(item))
            val localId = target ?: create(item)
            snapshot(profileId, viewId, remote, localId, refresh)
        }
        if (!preserveCheckpoint) {
            if (checkpoint == null) queries.clearCheckpoint(profileId, viewId)
            else queries.saveCheckpoint(profileId, viewId, checkpoint.nextOffset.toLong(), checkpoint.lastRemoteId)
        }
        ImportResult(created, linked, refreshed)
    }

    private fun create(item: RemoteItem): String {
        val id = Uuid.random().toString()
        if (item.kind == MediaKind.MOVIE) {
            database.libraryQueries.insertMovie(id, item.title.trim(), item.year?.toLong())
            database.libraryQueries.insertPersonal(id, null)
        } else {
            database.seriesQueries.insertSeries(id, item.title.trim())
            database.seriesQueries.savePersonal(id, null, 0, "")
        }
        return id
    }

    private fun snapshot(
        profile: String, view: String, item: RemoteItem, local: String, refresh: Boolean, conflict: Boolean = false,
    ) {
        val kind = item.kind.name
        if (refresh) {
            val updated = queries.refreshServerItem(
                view, item.title, item.year?.toLong(), item.favorite?.flag(), item.played?.flag(), item.positionTicks,
                conflict.flag(), profile, kind, item.id, local,
            )
            requireCurrent(updated.value == 1L)
        } else {
            queries.insertServerItem(
                profile, kind, item.id, view, local, item.title, item.year?.toLong(),
                item.favorite?.flag(), item.played?.flag(), item.positionTicks,
            )
        }
        for (key in item.identities()) {
            queries.insertServerIdentity(profile, kind, item.id, key.provider, key.id)
        }
    }

    override val movieDifferences get() = queries.movieDifferences().asFlow().mapToList(Dispatchers.IO).map { it.toSet() }

    override fun shelfPosterLinks(ref: MediaRef) = queries.shelfPosterLinks(ref.kind.name, ref.id) {
        id, kind, name, baseUrl, serverId, userId, username, remoteId, title, year, provider, externalId ->
        val profile = ServerProfile(id, ServerKind.valueOf(kind), name, baseUrl, serverId, userId, username)
        val link = ShelfPosterLink(profile, ref, remoteId, title, year?.toInt())
        val identity = if (provider != null && externalId != null) provider to externalId else null
        link to identity
    }.asFlow().mapToList(Dispatchers.IO).map { rows ->
        rows.groupBy({ it.first }, { it.second }).map { (link, ids) ->
            link.copy(externalIds = ids.filterNotNull().toMap())
        }
    }

    override fun movieSources(movieId: String) = queries.movieSources(movieId) {
        profile, view, remote, title, remoteTitle, favorite, remoteFavorite, played, position,
        localPlayed, rating, localPosition, conflict ->
        ServerBinding(
            profile, view, remote, MediaRef(MediaKind.MOVIE, movieId), title, remoteTitle,
            favorite == 1L, remoteFavorite?.let { it == 1L }, played?.let { it == 1L }, position,
            localPlayed = localPlayed == 1L, localRating = rating?.toInt(), localPositionTicks = localPosition,
            conflict = conflict == 1L,
        )
    }.asFlow().mapToList(Dispatchers.IO)

    private fun readBindings(profileId: String) = queries.serverBindings(profileId) {
        view, remote, kind, local, title, remoteTitle, favorite, remoteFavorite, played, position,
        localPlayed, rating, localPosition, conflict ->
        ServerBinding(
            profileId, view, remote, MediaRef(MediaKind.valueOf(kind), local), title, remoteTitle,
            favorite == 1L, remoteFavorite?.let { it == 1L }, played?.let { it == 1L }, position,
            localPlayed = localPlayed?.let { it == 1L }, localRating = rating?.toInt(), localPositionTicks = localPosition,
            conflict = conflict == 1L,
        )
    }.executeAsList()

    override suspend fun bindings(profileId: String) = withContext(Dispatchers.IO) { readBindings(profileId) }

    private fun requireBinding(expected: ServerBinding): LinkedIdentity {
        val ref = expected.ref
        val row = queries.bindingState(expected.profileId, ref.kind.name, expected.remoteId, ref.id)
            .executeAsOneOrNull() ?: throw ServerFailure(ServerError.STALE)
        requireCurrent(
            row.view_id == expected.viewId && row.remote_title == expected.remoteTitle &&
                row.local_title == expected.title && row.local_favorite == expected.localFavorite.flag() &&
                row.remote_favorite == expected.remoteFavorite?.flag() && row.played == expected.played?.flag() &&
                row.position_ticks == expected.positionTicks && row.local_rating == expected.localRating?.toLong() &&
                row.local_position_ticks == expected.localPositionTicks && row.sync_conflict == expected.conflict.flag() &&
                expected.localPlayed == (if (ref.kind == MediaKind.MOVIE) row.local_played == 1L else null),
        )
        return LinkedIdentity(ref, row.remote_title, row.release_year?.toInt())
    }

    private fun requireIdentity(expected: ServerBinding, fresh: RemoteItem, prior: LinkedIdentity) {
        requireCurrent(fresh.id == expected.remoteId && fresh.kind == expected.ref.kind)
        val ids = queries.bindingIdentities(expected.profileId, fresh.kind.name, fresh.id).executeAsList()
        for (row in ids) {
            val key = externalKey(fresh.kind, row.provider, row.external_id) ?: throw ServerFailure(ServerError.STALE)
            prior.keys.add(key)
        }
        requireCurrent(!prior.conflicts(fresh, fresh.identities()))
    }

    override suspend fun verifyBinding(expected: ServerBinding, fresh: RemoteItem) = withContext(Dispatchers.IO) {
        database.transaction { requireIdentity(expected, fresh, requireBinding(expected)) }
    }

    private fun requireSeries(expected: ServerBinding) {
        if (expected.ref.kind != MediaKind.SERIES) throw ServerFailure(ServerError.UNSUPPORTED)
        requireBinding(expected)
    }

    override suspend fun episodeStates(expected: ServerBinding) = withContext(Dispatchers.IO) {
        database.transactionWithResult {
            requireSeries(expected)
            database.seriesQueries.localEpisodeStates(expected.ref.id) { season, number, minutes, watched ->
                LocalEpisode(season.toInt(), number.toInt(), watched == 1L, minutes.toInt())
            }.executeAsList()
        }
    }

    private fun identities(expected: ServerBinding, localId: String = "") =
        database.episodeLinksQueries.episodeIdentities(expected.profileId, expected.remoteId, expected.ref.id, localId) {
            id, season, number, progress, watched, title, source, remoteId, remoteTitle ->
            EpisodeIdentity(id, LocalEpisode(season.toInt(), number.toInt(), watched == 1L, progress.toInt()),
                title.orEmpty(), source != null, remoteId, remoteTitle)
        }

    override suspend fun episodeIdentities(expected: ServerBinding) = withContext(Dispatchers.IO) {
        database.transactionWithResult {
            requireSeries(expected)
            identities(expected).executeAsList()
        }
    }

    private fun requireIdentity(expected: ServerBinding, identity: EpisodeIdentity) {
        requireSeries(expected)
        requireCurrent(identity.localId.isNotEmpty() && identities(expected, identity.localId).executeAsOneOrNull() == identity)
    }

    override suspend fun verifyEpisode(expected: ServerBinding, identity: EpisodeIdentity) = withContext(Dispatchers.IO) {
        database.transaction {
            requireIdentity(expected, identity)
            requireCurrent(identity.remoteId != null)
        }
    }

    override suspend fun setEpisodeLink(
        expected: ServerBinding, identity: EpisodeIdentity, remote: RemoteEpisode, link: Boolean,
    ) = write {
        requireIdentity(expected, identity)
        val old = identity.remoteId
        if (link) {
            // Both the remote ID and the local slot must still be free. Never replace another link.
            requireCurrent(old == null && identity.sameNumber(remote))
            if (!serverKey.matches(remote.id) || remote.title.trim().length !in 1..512 ||
                remote.title.any { it.isISOControl() } || credentialInTitle.containsMatchIn(remote.title)
            ) throw ServerFailure(ServerError.RESPONSE)
            val added = sync.bindEpisode(expected.profileId, expected.remoteId, remote.id, remote.title, identity.localId)
            requireCurrent(added.value == 1L)
        } else {
            val linkedId = old ?: throw ServerFailure(ServerError.STALE)
            requireCurrent(remote.id == linkedId || identity.sameNumber(remote))
            removeEpisodeLink(expected, identity, linkedId)
        }
    }

    override suspend fun unlinkSavedEpisode(expected: ServerBinding, identity: EpisodeIdentity) = write {
        requireIdentity(expected, identity)
        removeEpisodeLink(expected, identity, identity.remoteId ?: throw ServerFailure(ServerError.STALE))
    }

    private fun removeEpisodeLink(expected: ServerBinding, identity: EpisodeIdentity, remoteId: String) {
        val removed = database.episodeLinksQueries.unlinkEpisode(
            expected.profileId, expected.remoteId, remoteId, identity.localId,
        )
        requireCurrent(removed.value == 1L)
    }

    override suspend fun addEpisodes(expected: ServerBinding, episodes: List<RemoteEpisode>) = write {
        requireSeries(expected)
        val seriesId = expected.ref.id
        val series = database.seriesQueries
        val seasons = mutableMapOf<Int, String>()
        val ids = mutableSetOf<String>()
        val numbers = mutableSetOf<Pair<Int, Int>>()
        for (episode in episodes) {
            val ticks = episode.positionTicks ?: 0L
            val minutes = ticks / TICKS_PER_MINUTE
            val title = episode.title.trim()
            if (!serverKey.matches(episode.id) || episode.season < 0 || episode.number <= 0 ||
                title.length !in 1..512 || title.any { it.isISOControl() } ||
                ticks < 0 || minutes > Int.MAX_VALUE
            ) throw ServerFailure(ServerError.RESPONSE)
            if (!ids.add(episode.id) || !numbers.add(episode.season to episode.number)) {
                throw ServerFailure(ServerError.DUPLICATE)
            }
            val seasonId = seasons.getOrPut(episode.season) {
                series.ensureSeason(Uuid.random().toString(), seriesId, episode.season.toLong())
                series.seasonId(seriesId, episode.season.toLong()).executeAsOne()
            }
            // An episode created after preview must abort this page, even when it has no history.
            val episodeId = Uuid.random().toString()
            val added = series.importMissingEpisode(
                episodeId, seasonId, episode.number.toLong(), minutes, (episode.played == true).flag(),
            )
            requireCurrent(added.value == 1L)
            // Only the newly created episode gets a local title. Keep server keys and credentials out of exports.
            if (title != episode.id && title != expected.remoteId && !credentialInTitle.containsMatchIn(title)) {
                database.episodeDetailsQueries.saveEpisodeInfo(episodeId, title, null)
            }
            val linked = sync.bindEpisode(expected.profileId, expected.remoteId, episode.id, episode.title, episodeId)
            requireCurrent(linked.value == 1L)
        }
        episodes.size
    }

    override suspend fun watchedLinks(expected: ServerBinding) = withContext(Dispatchers.IO) {
        database.transactionWithResult {
            requireSeries(expected)
            sync.watchedEpisodes(expected.profileId, expected.remoteId, expected.ref.id) {
                id, title, season, number, progress, watched ->
                WatchedLink(id, title, LocalEpisode(season.toInt(), number.toInt(), watched == 1L, progress.toInt()))
            }.executeAsList()
        }
    }

    private fun requireWatched(lease: SyncLease, expected: ServerBinding, now: Long) {
        requireCurrent(lease.review && expected.profileId == lease.profileId)
        val renewed = sync.renewReview(now + LEASE_MS, lease.profileId, lease.id, now)
        requireCurrent(renewed.value == 1L)
        requireBinding(expected)
    }

    // Only read the selected episode during preflight, even for shows with thousands of links.
    private fun requireEpisodeLink(expected: ServerBinding, link: WatchedLink): String {
        val local = link.local
        requireCurrent(expected.ref.kind == MediaKind.SERIES)
        val id = sync.linkedEpisodeId(expected.profileId, expected.remoteId, link.remoteId, link.title)
            .executeAsOneOrNull() ?: throw ServerFailure(ServerError.STALE)
        val row = database.seriesQueries.episodeForReview(expected.ref.id, local.season.toLong(), local.number.toLong())
            .executeAsOneOrNull() ?: throw ServerFailure(ServerError.STALE)
        requireCurrent(row.id == id && row.watched == local.watched.flag() && row.progress_minutes == local.progressMinutes.toLong())
        return id
    }

    override suspend fun verifyWatched(
        lease: SyncLease, expected: ServerBinding, now: Long, link: WatchedLink?,
    ) = write {
        requireWatched(lease, expected, now)
        if (link != null) {
            requireCurrent(link.local.watched)
            requireEpisodeLink(expected, link)
        }
        Unit
    }

    override suspend fun adoptWatched(
        lease: SyncLease,
        expected: ServerBinding,
        link: WatchedLink?,
        now: Long,
    ) = write {
        requireWatched(lease, expected, now)
        val mark = if (link == null) {
            requireCurrent(expected.ref.kind == MediaKind.MOVIE && expected.localPlayed == false)
            markServerPlayed(expected)
            database.libraryQueries.updateSeenWithoutHistory(1, expected.ref.id)
        } else {
            requireCurrent(!link.local.watched)
            database.seriesQueries.markEpisodeSeen(requireEpisodeLink(expected, link))
        }
        requireCurrent(mark.value == 1L)
    }

    private fun updateLocalFavorite(ref: MediaRef, value: Boolean) {
        val changed = when (ref.kind) {
            MediaKind.MOVIE -> database.libraryQueries.updateFavorite(value.flag(), ref.id)
            MediaKind.SERIES -> queries.updateSeriesFavorite(value.flag(), ref.id)
            else -> throw ServerFailure(ServerError.UNSUPPORTED)
        }
        requireCurrent(changed.value == 1L)
    }

    override suspend fun commitFavorite(expected: ServerBinding, value: Boolean, pull: Boolean): Unit = write {
        requireBinding(expected)
        val ref = expected.ref
        if (pull) updateLocalFavorite(ref, value) else requireCurrent(value == expected.localFavorite)
        val updated = queries.updateServerFavorite(value.flag(), expected.profileId, ref.kind.name, expected.remoteId, ref.id)
        requireCurrent(updated.value == 1L)
    }

    override suspend fun commitPosition(expected: ServerBinding, ticks: Long, pull: Boolean) = write {
        if (expected.ref.kind != MediaKind.MOVIE) throw ServerFailure(ServerError.UNSUPPORTED)
        requireBinding(expected)
        requireCurrent(ticks >= 0)
        if (pull) {
            requireCurrent(database.libraryQueries.setMoviePosition(ticks, expected.ref.id).value == 1L)
        } else {
            requireCurrent(expected.localPositionTicks == ticks)
        }
        val updated = queries.updateServerMoviePosition(ticks, expected.profileId, expected.remoteId, expected.ref.id)
        requireCurrent(updated.value == 1L)
    }

    override suspend fun commitRating(expected: ServerBinding, rating: Int) = write {
        requireBinding(expected)
        requireCurrent(rating in 0..20)
        val updated = when (expected.ref.kind) {
            MediaKind.MOVIE -> database.libraryQueries.updateRating(rating.toLong(), expected.ref.id)
            MediaKind.SERIES -> queries.updateSeriesRating(rating.toLong(), expected.ref.id)
            else -> throw ServerFailure(ServerError.UNSUPPORTED)
        }
        requireCurrent(updated.value == 1L)
    }

    override suspend fun commitEpisode(
        expected: ServerBinding,
        original: EpisodeIdentity,
        field: PlaybackField,
        ticks: Long,
    ) = write {
        requireIdentity(expected, original)
        requireCurrent(original.remoteId != null)
        val series = database.seriesQueries
        val updated = when (field) {
            PlaybackField.POSITION -> {
                requireCurrent(ticks >= 0 && ticks / TICKS_PER_MINUTE <= Int.MAX_VALUE)
                series.setEpisodePosition(ticks / TICKS_PER_MINUTE, original.localId)
            }
            PlaybackField.PLAYED -> {
                requireCurrent(!original.local.watched)
                series.markEpisodeSeen(original.localId)
            }
            PlaybackField.RATING -> throw ServerFailure(ServerError.UNSUPPORTED)
        }
        requireCurrent(updated.value == 1L)
    }

    override suspend fun commitPlayed(expected: ServerBinding, pull: Boolean) = write {
        if (expected.ref.kind != MediaKind.MOVIE) throw ServerFailure(ServerError.UNSUPPORTED)
        requireBinding(expected)
        requireCurrent(expected.localPlayed == !pull)
        if (pull) {
            val mark = database.libraryQueries.updateSeenWithoutHistory(1, expected.ref.id)
            requireCurrent(mark.value == 1L)
        }
        markServerPlayed(expected)
    }

    private fun markServerPlayed(expected: ServerBinding) {
        val updated = queries.markServerMoviePlayed(expected.profileId, expected.remoteId, expected.ref.id)
        requireCurrent(updated.value == 1L)
    }

    override suspend fun unlink(expected: ServerBinding) = retirePosters(expected.profileId, expected) {
        requireBinding(expected)
        val deleted = queries.unlinkServerItem(expected.profileId, expected.ref.kind.name, expected.remoteId, expected.ref.id)
        requireCurrent(deleted.value == 1L)
    }

    override suspend fun status(profileId: String) = withContext(Dispatchers.IO) {
        database.transactionWithResult {
            val state = sync.syncState(profileId).executeAsOneOrNull() ?: return@transactionWithResult SyncStatus()
            val history = sync.recentReports(profileId) { at, outcome, checked, pulled, conflicts, watched ->
                SyncReport(at, SyncOutcome.valueOf(outcome), checked.toInt(), pulled.toInt(), conflicts.toInt(), watched.toInt())
            }.executeAsList()
            val options = SyncOptions(state.remember == 1L, state.interval_minutes.toInt())
            SyncStatus(options, state.next_at, history, sync.openConflicts(profileId).executeAsOne())
        }
    }

    override suspend fun configure(profileId: String, options: SyncOptions) = write {
        sync.ensureJob(profileId)
        val changed = sync.configureJob(options.remember.flag(), options.intervalMinutes.toLong(), profileId)
        requireCurrent(changed.value == 1L)
    }

    override suspend fun claim(profileId: String, now: Long, manual: Boolean) =
        claimJob(profileId, now, manual, review = false)

    override suspend fun claimReview(profileId: String, now: Long) =
        claimJob(profileId, now, manual = true, review = true)

    private suspend fun claimJob(profileId: String, now: Long, manual: Boolean, review: Boolean): SyncLease? = write {
        // Write before reading: the SQLite transaction serializes claims across separate driver instances.
        sync.ensureJob(profileId)
        val token = Uuid.random().toString()
        val claimed = sync.claimJob(token, now + LEASE_MS, review.flag(), profileId, now, manual.flag())
        if (claimed.value != 1L) return@write null
        val cursor = if (review) null else sync.syncState(profileId).executeAsOne().cursor_key
        SyncLease(profileId, token, cursor, review)
    }

    override suspend fun refresh(
        lease: SyncLease,
        expected: ServerBinding,
        fresh: RemoteItem?,
        now: Long,
    ) = write {
        val profile = lease.profileId
        requireCurrent(expected.profileId == profile)
        val renewed = if (lease.review) {
            sync.renewReview(now + LEASE_MS, profile, lease.id, now)
        } else {
            sync.advanceJob(now + LEASE_MS, expected.cursorKey(), profile, lease.id, now)
        }
        requireCurrent(renewed.value == 1L)
        val prior = try {
            requireBinding(expected)
        } catch (_: ServerFailure) {
            // A newer review, local edit or re-link supersedes the stale result.
            return@write SyncChange.CONFLICT
        }
        val ref = expected.ref
        fun flagConflict(): SyncChange {
            queries.flagServerConflict(profile, ref.kind.name, expected.remoteId, ref.id)
            return SyncChange.CONFLICT
        }
        if (fresh == null || fresh.title.isBlank() || (fresh.year ?: 1) !in 1..9999 ||
            (fresh.positionTicks ?: 0L) < 0
        ) return@write flagConflict()
        try {
            requireIdentity(expected, fresh, prior)
        } catch (_: ServerFailure) {
            return@write flagConflict()
        }
        val remote = fresh.favorite
        // A discrepancy belongs in the review queue. Only commitFavorite applies a user decision.
        val result = if (remote != null && remote != expected.localFavorite) SyncChange.CONFLICT else SyncChange.SAME
        val refreshed = fresh.copy(
            year = fresh.year ?: prior.year,
            favorite = remote ?: expected.remoteFavorite,
            played = fresh.played ?: expected.played,
            positionTicks = fresh.positionTicks ?: expected.positionTicks,
        )
        snapshot(profile, expected.viewId, refreshed, ref.id, refresh = true, conflict = result == SyncChange.CONFLICT)
        result
    }

    override suspend fun finish(lease: SyncLease, report: SyncReport): Unit = write {
        val profile = lease.profileId
        requireCurrent(sync.releaseJob(profile, lease.id, report.at, lease.review.flag()).value == 1L)
        if (!lease.review) {
            val state = sync.syncState(profile).executeAsOne()
            val retry = report.outcome == SyncOutcome.RETRY
            val delayMinutes = when (report.outcome) {
                SyncOutcome.RETRY -> minOf(60L, 1L shl state.failures.coerceIn(0, 6).toInt())
                SyncOutcome.PAUSED -> 1L
                else -> state.interval_minutes
            }
            val next = if (delayMinutes == 0L) 0L else report.at + delayMinutes * MINUTE_MS
            val cursor = if (report.outcome == SyncOutcome.SUCCESS) null else state.cursor_key
            sync.scheduleJob(next, if (retry) minOf(6L, state.failures + 1) else 0L, cursor, profile)
        }
        sync.recordReport(
            profile, report.at, report.outcome.name, report.checked.toLong(), report.pulled.toLong(),
            report.conflicts.toLong(), report.watched.toLong(),
        )
        sync.trimReports(profile)
    }
}

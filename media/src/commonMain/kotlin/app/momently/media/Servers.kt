package app.momently.media

import kotlinx.coroutines.flow.Flow

enum class ServerKind { EMBY, JELLYFIN }

data class ServerProfile(
    val id: String,
    val kind: ServerKind,
    val name: String,
    val baseUrl: String,
    val serverId: String,
    val userId: String,
    val username: String,
)

data class ServerView(val id: String, val name: String, val resumeOffset: Int? = null, val music: Boolean = false)
data class ImportCheckpoint(val nextOffset: Int, val lastRemoteId: String)

/** Artist and album IDs are meaningful only within the issuing server account. */
data class RemoteTrack(
    val artist: String,
    val collaborators: List<String> = emptyList(),
    val album: String = "",
    val albumArtist: String = "",
    val disc: Int? = null,
    val number: Int? = null,
    val genre: String = "",
    val artistId: String? = null,
    val albumId: String? = null,
    val recordingId: String? = null,
    val releaseId: String? = null,
)

data class RemoteItem(
    val id: String,
    val kind: MediaKind,
    val title: String,
    val year: Int? = null,
    val externalIds: Map<String, String> = emptyMap(),
    val favorite: Boolean? = null,
    val played: Boolean? = null,
    val positionTicks: Long? = null,
    val rating: Int? = null,
    val ratingUnsupported: Boolean = false,
    val track: RemoteTrack? = null,
)

data class ServerPage(val items: List<RemoteItem>, val nextOffset: Int?, val total: Int? = null)

data class RemoteEpisode(
    val id: String,
    val season: Int,
    val number: Int,
    val title: String,
    val played: Boolean?,
    val positionTicks: Long?,
)

data class EpisodePage(
    val items: List<RemoteEpisode>,
    val nextOffset: Int?,
    val total: Int? = null,
    val skipped: Int = 0,
)

data class LocalEpisode(val season: Int, val number: Int, val watched: Boolean, val progressMinutes: Int)

data class EpisodeIdentity(
    val localId: String,
    val local: LocalEpisode,
    val title: String,
    val fromTvmaze: Boolean,
    val remoteId: String?,
    val remoteTitle: String?,
) {
    fun sameNumber(episode: RemoteEpisode) = local.season == episode.season && local.number == episode.number
    fun matches(episode: RemoteEpisode) = remoteId == episode.id && remoteTitle == episode.title && sameNumber(episode)
}

/** Saved local mappings only. Absence from any remote page is not evidence of deletion. */
open class SavedEpisodeLinks(val binding: ServerBinding, val rows: List<EpisodeIdentity>)

data class EpisodeReview(
    val binding: ServerBinding,
    val offset: Int,
    val page: EpisodePage,
    val identities: List<EpisodeIdentity>,
    val embyPositionWrite: Boolean = false,
) {
    val existing = identities.map { it.local }
    private val byNumber = identities.associateBy { it.local.season to it.local.number }
    private val byId = identities.filter { it.remoteId != null }.associateBy { it.remoteId }

    // Prefer the previously linked identity over a reused season/number slot.
    fun identityFor(episode: RemoteEpisode) = byId[episode.id] ?: byNumber[episode.season to episode.number]

    val identityConflicts: Set<String> = page.items.mapNotNullTo(mutableSetOf()) { episode ->
        val identity = identityFor(episode)
        episode.id.takeIf { identity?.remoteId != null && !identity.matches(episode) }
    }
}

enum class ServerError { VAULT, BUSY, ADDRESS, AUTH, FORBIDDEN, OFFLINE, RESPONSE, ACCOUNT, STALE, DUPLICATE, UNSUPPORTED, ITEM_UNAVAILABLE }
/** A short-lived review of a missing item, valid only on the connection that issued it. */
class UnavailableLink(val binding: ServerBinding)

class ServerFailure(val reason: ServerError, val unavailable: UnavailableLink? = null) : Exception(reason.name)

enum class MatchKind { CONFLICT, LINKED, EXTERNAL, SUGGESTED, AMBIGUOUS, NEW }
data class LocalMatch(val id: String, val title: String, val year: Int? = null)
data class ImportMatch(val item: RemoteItem, val match: MatchKind, val candidates: List<LocalMatch>)
data class ImportPage(val rows: List<ImportMatch>, val nextOffset: Int?, val total: Int? = null)

// Omitting a row skips it. A null target explicitly requests a new local entry.
data class ImportChoice(
    val item: RemoteItem,
    val localId: String?,
    val expected: ImportMatch? = null,
    val manual: LocalMatch? = null,
)
data class ImportResult(val created: Int, val linked: Int, val refreshed: Int)

data class ServerBinding(
    val profileId: String,
    val viewId: String,
    val remoteId: String,
    val ref: MediaRef,
    val title: String,
    val remoteTitle: String,
    val localFavorite: Boolean,
    val remoteFavorite: Boolean?,
    val played: Boolean?,
    val positionTicks: Long?,
    val localPlayed: Boolean? = null,
    val localRating: Int? = null,
    val localPositionTicks: Long? = null,
    val conflict: Boolean = false,
)

interface ServerSyncStore {
    suspend fun commitPosition(expected: ServerBinding, ticks: Long, pull: Boolean)
    suspend fun commitRating(expected: ServerBinding, rating: Int)
    suspend fun commitEpisode(expected: ServerBinding, original: EpisodeIdentity, field: PlaybackField, ticks: Long)
    suspend fun verifyBinding(expected: ServerBinding, fresh: RemoteItem)
    suspend fun bindings(profileId: String): List<ServerBinding>
    suspend fun commitPlayed(expected: ServerBinding, pull: Boolean)
    suspend fun commitFavorite(expected: ServerBinding, value: Boolean, pull: Boolean)
    suspend fun unlink(expected: ServerBinding)
}

data class WatchedLink(val remoteId: String, val title: String, val local: LocalEpisode)

interface ServerStore : ServerSyncStore, SyncStore, ServerHistoryControls {
    val movieDifferences: Flow<Set<String>>
    fun movieSources(movieId: String): Flow<List<ServerBinding>>
    suspend fun clearPosters(profileId: String)
    suspend fun claimReview(profileId: String, now: Long): SyncLease?
    suspend fun watchedLinks(expected: ServerBinding): List<WatchedLink>
    suspend fun verifyWatched(lease: SyncLease, expected: ServerBinding, now: Long, link: WatchedLink? = null)
    suspend fun adoptWatched(lease: SyncLease, expected: ServerBinding, link: WatchedLink?, now: Long)
    suspend fun findLocal(kind: MediaKind, query: String): List<LocalMatch>
    suspend fun episodeStates(expected: ServerBinding): List<LocalEpisode>
    suspend fun episodeIdentities(expected: ServerBinding): List<EpisodeIdentity>
    suspend fun verifyEpisode(expected: ServerBinding, identity: EpisodeIdentity)
    suspend fun unlinkSavedEpisode(expected: ServerBinding, identity: EpisodeIdentity)
    suspend fun setEpisodeLink(expected: ServerBinding, identity: EpisodeIdentity, remote: RemoteEpisode, link: Boolean)
    suspend fun addEpisodes(expected: ServerBinding, episodes: List<RemoteEpisode>): Int
    val profiles: Flow<List<ServerProfile>>
    suspend fun save(profile: ServerProfile)
    suspend fun remove(profileId: String)
    suspend fun preview(profileId: String, items: List<RemoteItem>): List<ImportMatch>
    suspend fun checkpoints(profileId: String): Map<String, ImportCheckpoint>
    suspend fun apply(
        profileId: String,
        viewId: String,
        choices: List<ImportChoice>,
        checkpoint: ImportCheckpoint? = null,
        preserveCheckpoint: Boolean = false,
    ): ImportResult
}

enum class SyncDirection { PULL, PUSH }

data class FavoriteReview(
    val binding: ServerBinding,
    val remoteFavorite: Boolean,
    val played: Boolean?,
    val positionTicks: Long?,
    val remoteRating: Int? = null,
    val ratingUnsupported: Boolean = false,
    val embyPositionWrite: Boolean = false,
)

interface ServerManager : SyncControls, PlaybackControls, ServerHistoryControls {
    suspend fun previewPoster(profile: ServerProfile, expected: ServerBinding): Artwork =
        throw ServerFailure(ServerError.UNSUPPORTED)
    fun posterActive(profile: ServerProfile, artwork: Artwork): Flow<Boolean> = kotlinx.coroutines.flow.flowOf(false)
    fun discardPoster(profile: ServerProfile, artwork: Artwork) {}
    suspend fun confirmPoster(profile: ServerProfile, expected: ServerBinding, artwork: Artwork, store: EnrichmentStore) {
        throw ServerFailure(ServerError.UNSUPPORTED)
    }
    suspend fun findLocal(kind: MediaKind, query: String): List<LocalMatch>
    suspend fun episodes(profile: ServerProfile, expected: ServerBinding, offset: Int): EpisodeReview
    suspend fun importEpisodes(profile: ServerProfile, review: EpisodeReview, selectedIds: Set<String>): Int
    suspend fun setEpisodeLink(profile: ServerProfile, review: EpisodeReview, remoteId: String, link: Boolean)
    suspend fun savedEpisodeLinks(profile: ServerProfile, expected: ServerBinding): SavedEpisodeLinks =
        throw ServerFailure(ServerError.UNSUPPORTED)
    suspend fun unlinkSavedEpisode(profile: ServerProfile, snapshot: SavedEpisodeLinks, localId: String) {
        throw ServerFailure(ServerError.UNSUPPORTED)
    }
    suspend fun bindings(profile: ServerProfile): List<ServerBinding>
    suspend fun unlink(profile: ServerProfile, expected: ServerBinding)
    fun discardUnavailable(profile: ServerProfile, preview: UnavailableLink) {}
    suspend fun unlinkUnavailable(profile: ServerProfile, preview: UnavailableLink) {
        throw ServerFailure(ServerError.UNSUPPORTED)
    }
    suspend fun compare(profile: ServerProfile, expected: ServerBinding): FavoriteReview
    suspend fun syncPlayed(profile: ServerProfile, review: FavoriteReview, direction: SyncDirection)
    suspend fun syncFavorite(profile: ServerProfile, review: FavoriteReview, direction: SyncDirection)
    val profiles: Flow<List<ServerProfile>>
    val connected: Flow<Set<String>>
    suspend fun login(kind: ServerKind, name: String, baseUrl: String, username: String, password: String): ServerProfile
    suspend fun reconnect(profile: ServerProfile, password: String)
    suspend fun signOut(profile: ServerProfile)
    suspend fun remove(profile: ServerProfile)
    suspend fun views(profile: ServerProfile): List<ServerView>
    /** A read-only scan never grants import consent or consumes an existing import preview. */
    suspend fun discover(profile: ServerProfile, view: ServerView, offset: Int): ImportPage =
        throw ServerFailure(ServerError.UNSUPPORTED)
    suspend fun previewDiscovery(profile: ServerProfile, view: ServerView, offset: Int): ImportPage =
        throw ServerFailure(ServerError.UNSUPPORTED)
    suspend fun preview(profile: ServerProfile, view: ServerView, offset: Int): ImportPage
    suspend fun importItems(profile: ServerProfile, view: ServerView, choices: List<ImportChoice>): ImportResult
}


enum class PlaybackField { POSITION, PLAYED, RATING }

interface PlaybackControls {
    suspend fun syncField(profile: ServerProfile, review: FavoriteReview, field: PlaybackField, direction: SyncDirection)
    suspend fun syncEpisode(
        profile: ServerProfile, review: EpisodeReview, remoteId: String, field: PlaybackField, direction: SyncDirection,
    ) { throw ServerFailure(ServerError.UNSUPPORTED) }
}

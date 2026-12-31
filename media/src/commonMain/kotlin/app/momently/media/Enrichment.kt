package app.momently.media

import kotlinx.coroutines.flow.Flow

const val MAX_ARTWORK_BYTES = 5 * 1024 * 1024

data class MediaRef(val kind: MediaKind, val id: String)

enum class ProviderId { WIKIDATA, TVMAZE, MUSICBRAINZ, FREETOGAME, STEAM, IGDB, STEAMGRIDDB, TMDB }

data class MetadataCandidate(
    val provider: ProviderId,
    val externalId: String,
    val title: String,
    val description: String,
    val language: String,
    val sourceUrl: String,
    val imageUrl: String? = null,
    val screen: ScreenInfo? = null,
)

/** Typed search hints stay separate from persistent public snapshots. */
data class EntrySuggestion(
    val candidate: MetadataCandidate,
    val artist: String = "",
    val facts: WikiFacts = WikiFacts(),
)

interface MetadataProvider {
    suspend fun suggestions(kind: MediaKind, query: String, language: String) =
        search(kind, query, language).map { EntrySuggestion(it) }

    val id: ProviderId
    suspend fun search(kind: MediaKind, query: String, language: String): List<MetadataCandidate>
}

enum class ArtworkSource { FILE, URL, TVMAZE, FREETOGAME, COVER_ART_ARCHIVE, SERVER, TMDB, STEAM, EPIC }

enum class ArtworkRole { COVER, BACKDROP, LOGO, SCREENSHOT, ARTIST }

/** A particular issue of an album or single, distinct from the linked recording. */
data class ReleaseCover(val releaseId: String, val title: String, val edition: String) {
    val imageUrl get() = "https://coverartarchive.org/release/$releaseId/front-500"
    val sourceUrl get() = "https://musicbrainz.org/release/$releaseId"
}

data class RecordingRelease(val id: String, val album: String, val artist: String, val edition: String)
data class ReleasePage(val entries: List<RecordingRelease>, val nextOffset: Int?)
data class TrackLocation(val disc: Int, val track: Int)

data class Artwork(
    val source: ArtworkSource,
    val url: String?,
    val width: Int,
    val height: Int,
    val bytes: ByteArray?,
    val linkedId: String? = null,
    val expiresAtMillis: Long? = null,
)

class ImageCacheDenied : IllegalArgumentException()
class ProviderBusyException : Exception()
class ProviderAccessException : Exception()

/** Session-only results are deliberately incompatible with the persisted snapshot type. */
data class ScreenPreview(val title: String, val date: String, val overview: String, val sourceUrl: String)

data class WikiMatchEvidence(
    val year: Int? = null,
    val steamIds: List<String> = emptyList(),
    val tmdbIds: List<String> = emptyList(),
    val tvMazeIds: List<String> = emptyList(),
)

interface MetadataService {
    suspend fun musicBrainzRecording(id: String): EntrySuggestion = throw ProviderAccessException()
    suspend fun tvMazeDetails(id: String): MetadataCandidate = throw ProviderAccessException()
    suspend fun wikiMatchEvidence(kind: MediaKind, ids: List<String>): Map<String, WikiMatchEvidence> = emptyMap()

    suspend fun steamDetails(id: String, language: String): EntrySuggestion = throw ProviderAccessException()

    /** Display labels from the store. Save only the canonical Steam page for a selected AppID. */
    suspend fun searchSteamGames(query: String, language: String): List<MetadataCandidate> = emptyList()
    suspend fun defaultPoster(kind: MediaKind, provider: ProviderId, id: String, language: String): String? = null
    suspend fun hasTmdbToken(): Boolean = false
    suspend fun connectTmdb(token: String): Unit = throw ProviderAccessException()
    suspend fun disconnectTmdb(): Unit = throw ProviderAccessException()
    suspend fun tmdbImages(kind: MediaKind, selected: MetadataCandidate): List<ScreenImage> =
        throw ProviderAccessException()
    suspend fun tmdbSeason(selected: MetadataCandidate, season: ScreenSeason): ScreenSeasonDetails =
        throw ProviderAccessException()
    suspend fun tmdbPreview(image: ScreenImage): Artwork = throw ProviderAccessException()
    suspend fun tmdbDetails(kind: MediaKind, selected: MetadataCandidate): MetadataCandidate = throw ProviderAccessException()
    suspend fun suggestions(provider: ProviderId, kind: MediaKind, query: String, language: String) =
        search(provider, kind, query, language).map { EntrySuggestion(it) }

    suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate>
    suspend fun wikiGames(page: MetadataCandidate, language: String): List<MetadataCandidate> = throw ProviderAccessException()
    /** A display-only Commons thumbnail bound to a confirmed Wikidata item. Never persist or export. */
    suspend fun wikiPreview(itemId: String): Artwork? = null
    suspend fun wikiFacts(kind: MediaKind, itemId: String, language: String): WikiFacts = throw ProviderAccessException()
    suspend fun episodes(provider: ProviderId, showId: String): EpisodeCatalog = throw ProviderAccessException()
    suspend fun releases(recording: String, offset: Int): ReleasePage = throw ProviderAccessException()
    suspend fun positions(recording: String, release: String): List<TrackLocation> = throw ProviderAccessException()
    suspend fun releaseCovers(recordingId: String): List<ReleaseCover> = emptyList()
    suspend fun previewTmdb(kind: MediaKind, query: String, language: String, readToken: String): List<ScreenPreview> =
        throw ProviderAccessException()
    suspend fun download(source: ArtworkSource, url: String): Artwork
}

data class UnavailableOriginal(
    val ref: MediaRef,
    val title: String,
    val role: ArtworkRole,
    val trashed: Boolean,
)

data class ArtworkUsage(
    val originals: Long,
    val downloads: Long,
    val thumbnails: Long,
    val cleanupPending: Boolean = false,
    val unavailable: List<UnavailableOriginal> = emptyList(),
)

/** Provider snapshots and the selected cover have a lifecycle independent of personal records. */
data class CandidateOwner(val id: String, val externalId: String, val trashed: Boolean)
class AlreadyLinked : Exception()

interface EnrichmentStore {
    fun identities(ref: MediaRef): Flow<Map<ProviderId, String>> = kotlinx.coroutines.flow.flowOf(emptyMap())
    suspend fun gameRoles(): Map<String, Set<String>> = emptyMap()
    suspend fun matchIdentities(): Map<MediaRef, Map<ProviderId, String>> = workIdentities()
    /** Local comparison only. Never serialize catalog snapshots as portable identity fields. */
    suspend fun workMetadata(): Map<MediaRef, List<MetadataCandidate>> = emptyMap()
    suspend fun workIdentities(): Map<MediaRef, Map<ProviderId, String>> = emptyMap()
    /** Unexpired local running times in minutes. A series value is an episode estimate. */
    val screenRuntimes: Flow<Map<MediaRef, Int>> get() = kotlinx.coroutines.flow.flowOf(emptyMap())

    suspend fun clearTmdb(): Unit = throw ProviderAccessException()
    fun owners(kind: MediaKind, provider: ProviderId, ids: List<String>): Flow<List<CandidateOwner>> =
        kotlinx.coroutines.flow.flowOf(emptyList())

    fun customFields(ref: MediaRef): Flow<List<CustomField>>
    suspend fun saveCustomField(ref: MediaRef, field: CustomField, previous: CustomField? = null)
    suspend fun deleteCustomField(ref: MediaRef, expected: CustomField)
    fun links(ref: MediaRef): Flow<List<MetadataCandidate>>
    suspend fun linkWikiGame(ref: MediaRef, expectedPage: MetadataCandidate, wiki: MetadataCandidate): Unit =
        throw ProviderAccessException()
    suspend fun linkGamePage(
        ref: MediaRef, expectedItem: String, previous: MetadataCandidate?, page: MetadataCandidate,
    )
    suspend fun link(ref: MediaRef, candidate: MetadataCandidate)
    suspend fun unlink(ref: MediaRef, provider: ProviderId)
    fun artwork(ref: MediaRef, role: ArtworkRole = ArtworkRole.COVER): Flow<Artwork?>
    /** Refresh bypasses just the cached preview. It never downloads or replaces the source. */
    fun thumbnail(ref: MediaRef, refresh: Boolean = false, render: suspend (Artwork) -> ByteArray): Flow<Artwork?>
    suspend fun setArtwork(ref: MediaRef, artwork: Artwork, role: ArtworkRole = ArtworkRole.COVER)
    suspend fun removeArtwork(ref: MediaRef, role: ArtworkRole = ArtworkRole.COVER)
    suspend fun artworkUsage(verifyOriginals: Boolean = false): ArtworkUsage
    suspend fun clearCache()
}

class WorkIdentityConflict : IllegalArgumentException("Conflicting work identities")

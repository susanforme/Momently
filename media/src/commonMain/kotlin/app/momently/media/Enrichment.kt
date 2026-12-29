package app.momently.media

import kotlinx.coroutines.flow.Flow

const val MAX_ARTWORK_BYTES = 5 * 1024 * 1024

data class MediaRef(val kind: MediaKind, val id: String)

enum class ProviderId { WIKIDATA, TVMAZE, MUSICBRAINZ }

data class MetadataCandidate(
    val provider: ProviderId,
    val externalId: String,
    val title: String,
    val description: String,
    val language: String,
    val sourceUrl: String,
    val imageUrl: String? = null,
)

interface MetadataProvider {
    val id: ProviderId
    suspend fun search(kind: MediaKind, query: String, language: String): List<MetadataCandidate>
}

enum class ArtworkSource { FILE, URL, TVMAZE }

data class Artwork(
    val source: ArtworkSource,
    val url: String?,
    val width: Int,
    val height: Int,
    val bytes: ByteArray?,
    val linkedId: String? = null,
)

class ProviderBusyException : Exception()

interface MetadataService {
    suspend fun search(provider: ProviderId, kind: MediaKind, query: String, language: String): List<MetadataCandidate>
    suspend fun download(source: ArtworkSource, url: String): Artwork
}

/** Provider snapshots and the selected cover have a lifecycle independent of personal records. */
interface EnrichmentStore {
    fun links(ref: MediaRef): Flow<List<MetadataCandidate>>
    suspend fun link(ref: MediaRef, candidate: MetadataCandidate)
    suspend fun unlink(ref: MediaRef, provider: ProviderId)
    fun artwork(ref: MediaRef): Flow<Artwork?>
    fun thumbnail(ref: MediaRef, render: suspend (Artwork) -> ByteArray): Flow<Artwork?>
    suspend fun setArtwork(ref: MediaRef, artwork: Artwork)
    suspend fun removeArtwork(ref: MediaRef)
    suspend fun clearCache()
}

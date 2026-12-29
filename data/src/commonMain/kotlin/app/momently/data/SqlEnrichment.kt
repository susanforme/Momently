package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.db.MomentlyDatabase
import app.momently.media.Artwork
import app.momently.media.ArtworkSource
import app.momently.media.EnrichmentStore
import app.momently.media.MAX_ARTWORK_BYTES
import app.momently.media.MediaRef
import app.momently.media.MetadataCandidate
import app.momently.media.ProviderId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext

// Keep each SQLite row comfortably below Android's CursorWindow size.
private const val CHUNK_BYTES = 512 * 1024
private const val CACHE_BYTES = 32L * 1024 * 1024

internal class SqlEnrichment(private val database: MomentlyDatabase) : EnrichmentStore {
    private val queries = database.enrichmentQueries

    private fun requireOwner(ref: MediaRef) {
        require(queries.mediaOwner(ref.kind.name, ref.id).executeAsOne() == 1L)
    }

    private fun snapshots(ref: MediaRef) = queries.metadataLinks(ref.kind.name, ref.id) {
        provider, id, title, description, language, source, image ->
        MetadataCandidate(ProviderId.valueOf(provider), id, title, description, language, source, image)
    }

    private fun tvmaze(ref: MediaRef) = snapshots(ref).executeAsList().find { it.provider == ProviderId.TVMAZE }

    override fun links(ref: MediaRef) = snapshots(ref).asFlow().mapToList(Dispatchers.IO)

    override suspend fun link(ref: MediaRef, candidate: MetadataCandidate) = withContext(Dispatchers.IO) {
        require(candidate.externalId.isNotBlank() && candidate.title.isNotBlank())
        database.transaction {
            requireOwner(ref)
            if (candidate.provider == ProviderId.TVMAZE) {
                val old = tvmaze(ref)
                if (old == null || old.externalId != candidate.externalId || old.imageUrl != candidate.imageUrl) {
                    queries.deleteTvmazeCover(ref.kind.name, ref.id)
                }
            }
            queries.saveLink(
                ref.kind.name, ref.id, candidate.provider.name, candidate.externalId, candidate.title,
                candidate.description, candidate.language, candidate.sourceUrl, candidate.imageUrl,
            )
        }
    }

    override suspend fun unlink(ref: MediaRef, provider: ProviderId) = withContext(Dispatchers.IO) {
        database.transaction {
            if (provider == ProviderId.TVMAZE) queries.deleteTvmazeCover(ref.kind.name, ref.id)
            queries.deleteLink(ref.kind.name, ref.id, provider.name)
        }
    }

    override fun artwork(ref: MediaRef): Flow<Artwork?> = queries.selectedArtwork(ref.kind.name, ref.id)
        .asFlow()
        // Only a fresh subscription counts as access. Table invalidations must not reorder the LRU.
        .onStart { queries.touchCacheEntry(ref.kind.name, ref.id) }
        .map { query ->
            val rows = query.executeAsList()
            val cover = rows.firstOrNull() ?: return@map null
            val chunks = rows.mapNotNull { it.payload }
            val bytes = if (chunks.isEmpty()) null else ByteArray(chunks.sumOf { it.size }).also { result ->
                var offset = 0
                for (chunk in chunks) {
                    chunk.copyInto(result, offset)
                    offset += chunk.size
                }
            }
            Artwork(ArtworkSource.valueOf(cover.art_source), cover.url, cover.width.toInt(), cover.height.toInt(), bytes)
        }
        .flowOn(Dispatchers.IO)

    override suspend fun setArtwork(ref: MediaRef, artwork: Artwork) = withContext(Dispatchers.IO) {
        val bytes = requireNotNull(artwork.bytes)
        require(bytes.size in 1..MAX_ARTWORK_BYTES && artwork.width > 0 && artwork.height > 0)
        val remote = artwork.source != ArtworkSource.FILE
        if (remote) require(artwork.url?.startsWith("https://", ignoreCase = true) == true)
        else require(artwork.url == null)
        database.transaction {
            requireOwner(ref)
            if (artwork.source == ArtworkSource.TVMAZE) require(tvmaze(ref)?.imageUrl == artwork.url)
            val kind = ref.kind.name
            queries.deleteArtwork(kind, ref.id)
            queries.saveArtwork(kind, ref.id, artwork.source.name, artwork.url, artwork.width.toLong(), artwork.height.toLong())
            for (offset in bytes.indices step CHUNK_BYTES) {
                val chunk = bytes.copyOfRange(offset, minOf(offset + CHUNK_BYTES, bytes.size))
                queries.saveChunk(kind, ref.id, (offset / CHUNK_BYTES).toLong(), chunk)
            }
            if (remote) {
                queries.saveCacheEntry(kind, ref.id, bytes.size.toLong())
                trimCache()
            }
        }
    }

    private fun trimCache() {
        var total = 0L
        for (row in queries.cachedCovers().executeAsList()) {
            total += row.byte_count
            if (total > CACHE_BYTES) {
                queries.evictChunks(row.media_kind, row.media_id)
                queries.evictCacheEntry(row.media_kind, row.media_id)
            }
        }
    }

    override suspend fun removeArtwork(ref: MediaRef) = withContext(Dispatchers.IO) {
        database.transaction { queries.deleteArtwork(ref.kind.name, ref.id) }
    }

    override suspend fun clearCache() = withContext(Dispatchers.IO) {
        database.transaction {
            queries.clearRemoteChunks()
            queries.clearCacheIndex()
        }
    }
}

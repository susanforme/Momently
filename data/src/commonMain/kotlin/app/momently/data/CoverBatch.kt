package app.momently.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.momently.data.providers.checkedCoverUrl
import app.momently.data.providers.steamCover
import app.momently.db.MomentlyDatabase
import app.momently.media.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

enum class CoverIssue { NotLinked, NoImage, Expired, Unsupported, Invalid, Protected }

class CoverOffer internal constructor(
    val ref: MediaRef,
    val title: String,
    val provider: ProviderId?,
    val issue: CoverIssue?,
    internal val source: ArtworkSource?,
    internal val externalId: String?,
    internal val address: String?,
    internal val automatic: Set<ProviderId>? = null,
) {
    val store: GameStore? get() = when (source) {
        ArtworkSource.STEAM -> GameStore.STEAM
        ArtworkSource.EPIC -> GameStore.EPIC
        else -> null
    }
    val requiresPermission get() = provider == ProviderId.FREETOGAME

    // Only the fixed public page for a confirmed Grid ID may leave the app.
    val gridPage: String? get() {
        if (ref.kind != MediaKind.GAME || provider != ProviderId.STEAMGRIDDB || issue != CoverIssue.Unsupported) return null
        val id = externalId ?: return null
        return GamePage.SteamGridDb.resolve(id)?.takeIf { it.externalId == id }?.sourceUrl
    }
}

class CoverChanged : Exception()

class CoverRequest internal constructor(val allowPreview: Boolean, val wikiId: String?)

val EnrichmentStore.coverBatch: CoverBatch? get() = (this as? SqlEnrichment)?.coverBatch

/** This path can fill the bounded download cache only. It never imports an original. */
class CoverBatch internal constructor(
    private val db: MomentlyDatabase,
    private val files: ArtworkFiles,
    private val commit: suspend (CoverOffer, Artwork) -> Unit,
) {
    private val replaceable = setOf(
        ArtworkSource.TMDB.name, ArtworkSource.TVMAZE.name, ArtworkSource.FREETOGAME.name,
        ArtworkSource.STEAM.name, ArtworkSource.EPIC.name,
    )

    suspend fun scan(): List<CoverOffer> = withContext(Dispatchers.IO) {
        options(null).sortedBy { it.issue != null }
    }

    // Observe only while a visible tile has no local bitmap. A relink can supply a
    // poster without changing the artwork table or requiring a navigation round trip.
    fun requests(ref: MediaRef) = db.batchCoversQueries.coverOptions(ref.kind.name, ref.id)
        .asFlow().mapToList(Dispatchers.IO).distinctUntilChanged().map { rows ->
            val first = rows.firstOrNull() ?: return@map null
            if (first.hidden_id != null || first.art_source != null && first.art_source !in replaceable) return@map null
            CoverRequest(
                allowPreview = first.art_source == null,
                wikiId = rows.firstOrNull { it.provider == ProviderId.WIKIDATA.name }?.external_id,
            )
        }

    suspend fun automatic(ref: MediaRef, enabled: Set<ProviderId>): CoverOffer? = withContext(Dispatchers.IO) {
        if (enabled.isEmpty() || ref.kind == MediaKind.MUSIC) return@withContext null
        options(ref, enabled).singleOrNull()?.takeIf { it.issue == null }
    }

    suspend fun validate(offer: CoverOffer) = withContext(Dispatchers.IO) { checkCurrent(offer) }

    private fun options(ref: MediaRef?, enabled: Set<ProviderId>? = null): List<CoverOffer> {
        val now = artworkNow()
        val rows = db.batchCoversQueries.coverOptions(ref?.kind?.name.orEmpty(), ref?.id.orEmpty()).executeAsList()
        return rows.groupBy { MediaRef(MediaKind.valueOf(it.kind), it.id) }.mapNotNull { (owner, links) ->
            val first = links.first()
            if (enabled != null && first.hidden_id != null) return@mapNotNull null
            if (first.art_source != null && first.art_source !in replaceable) {
                return@mapNotNull CoverOffer(owner, first.title, null, CoverIssue.Protected, null, null, null)
            }
            val key = first.file_key
            if (key != null && (first.expires_at ?: 0L) > now && files.hasDownload(key)) return@mapNotNull null
            // Epic has a holding identity, not a metadata page. Use only its reviewed CDN reference.
            val epic = first.epic_image
            if (epic != null && isEpicArtwork(epic) && (first.art_source == ArtworkSource.EPIC.name ||
                    (first.art_source == null && links.none { it.provider == ProviderId.STEAM.name }))) {
                return@mapNotNull CoverOffer(owner, first.title, null, null, ArtworkSource.EPIC, first.epic_id, epic, enabled)
            }
            links.map { link ->
                val provider = link.provider?.let { ProviderId.valueOf(it) }
                val source = when (provider) {
                    ProviderId.TMDB if owner.kind == MediaKind.MOVIE || owner.kind == MediaKind.SERIES -> ArtworkSource.TMDB
                    ProviderId.TVMAZE if owner.kind == MediaKind.SERIES -> ArtworkSource.TVMAZE
                    ProviderId.STEAM if owner.kind == MediaKind.GAME -> ArtworkSource.STEAM
                    ProviderId.FREETOGAME if owner.kind == MediaKind.GAME -> ArtworkSource.FREETOGAME
                    else -> null
                }
                val address = if (source == ArtworkSource.STEAM) link.external_id?.let(::steamCover) else link.image_url
                val issue = when {
                    provider == null -> CoverIssue.NotLinked
                    source == null -> CoverIssue.Unsupported
                    enabled != null && provider != ProviderId.STEAM && provider !in enabled -> CoverIssue.Unsupported
                    source == ArtworkSource.TMDB && (link.screen_expires ?: 0L) <= now -> CoverIssue.Expired
                    address == null -> CoverIssue.NoImage
                    link.art_source != null && (link.art_source != source.name || link.url != address) -> CoverIssue.Unsupported
                    runCatching { checkedCoverUrl(source, address) }.getOrNull() != address -> CoverIssue.Invalid
                    else -> null
                }
                CoverOffer(owner, first.title, provider, issue, source, link.external_id, address.takeIf { issue == null }, enabled)
            }.minBy { (if (it.issue == null) 0 else 10) + when (it.provider) {
                ProviderId.TMDB, ProviderId.STEAM -> 0
                ProviderId.TVMAZE, ProviderId.FREETOGAME, ProviderId.STEAMGRIDDB -> 1
                else -> 2
            } }
        }
    }

    // Called before requesting an image and again inside the write transaction.
    internal fun checkCurrent(offer: CoverOffer) {
        val current = options(offer.ref, offer.automatic).singleOrNull()
        if (current == null || current.issue != null || current.source != offer.source ||
            current.address != offer.address || current.externalId != offer.externalId || current.title != offer.title) {
            throw CoverChanged()
        }
    }

    suspend fun preview(offer: CoverOffer, service: MetadataService): Artwork {
        require(offer.issue == null)
        withContext(Dispatchers.IO) { checkCurrent(offer) }
        return service.download(checkNotNull(offer.source), checkNotNull(offer.address)).also { verify(offer, it) }
    }

    private fun verify(offer: CoverOffer, image: Artwork) {
        require(offer.issue == null && image.source == offer.source && image.url == offer.address)
        if ((image.expiresAtMillis ?: 0L) <= artworkNow()) throw ImageCacheDenied()
        val info = inspectArtwork(checkNotNull(image.bytes))
        require(info.width == image.width && info.height == image.height)
    }

    suspend fun cache(offer: CoverOffer, image: Artwork, permission: Boolean = false) {
        require(!offer.requiresPermission || permission)
        verify(offer, image)
        commit(offer, image)
    }
}

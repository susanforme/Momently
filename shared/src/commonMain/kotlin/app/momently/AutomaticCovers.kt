package app.momently

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import app.momently.data.coverBatch
import app.momently.media.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlin.time.Clock

// Multiple views of one title recheck the cache under the same lock. The bounded
// stripes do not retain identifiers from rows that have scrolled out of view.
internal class CoverQueue {
    private val locks = Array(32) { Mutex() }
    private val downloads = Semaphore(3)

    suspend fun <T> fetch(ref: MediaRef, block: suspend () -> T): T =
        locks[ref.hashCode().mod(locks.size)].withLock { downloads.withPermit { block() } }
}

internal suspend fun EntrySources.loadCover(ref: MediaRef, enabled: Set<ProviderId>, language: String? = null): Artwork? {
    val batch = store.coverBatch ?: return null
    return covers.fetch(ref) {
        val offer = batch.automatic(ref, enabled, service) ?: return@fetch null
        val art = batch.preview(offer, service, language)
        CoverDecoder().decode(art)
        currentCoroutineContext().ensureActive()
        if (offer.requiresPermission) batch.validate(offer) else batch.cache(offer, art)
        art
    }
}

private suspend fun <T> optionalCover(block: suspend () -> T?): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    // Offline, stale and unsupported responses leave the local card usable.
    null
}

private suspend fun ProduceStateScope<ImageBitmap?>.preview(art: Artwork) {
    val deadline = art.expiresAtMillis ?: return
    val image = art.thumbnail() ?: return
    val remaining = deadline - Clock.System.now().toEpochMilliseconds()
    if (remaining > 0) {
        value = image
        delay(remaining)
        value = null
    }
}

@Composable
internal fun missingCover(sources: EntrySources, ref: MediaRef): ImageBitmap? {
    val data = LocalAppearance.current?.data ?: return null
    if (ref.kind == MediaKind.MUSIC || !data.autoCovers || LocalSearchPreview.current) return null
    val enabled = data[ref.kind].toSet()
    if (enabled.isEmpty()) return null
    val batch = sources.store.coverBatch ?: return null
    val language = preferredMetadataLanguage()
    return key(sources, ref, enabled, language) {
        produceState<ImageBitmap?>(null) {
            // Skip transient tiles during fast scrolling and let local edits settle.
            delay(150)
            optionalCover {
                batch.requests(ref).collectLatest { request ->
                    value = null
                    if (request == null) return@collectLatest
                    val image = optionalCover { sources.loadCover(ref, enabled, language) }
                    if (image != null) {
                        // Persistent downloads arrive through the local thumbnail flow.
                        if (image.source == ArtworkSource.FREETOGAME) preview(image)
                        return@collectLatest
                    }
                    if (!request.allowPreview) return@collectLatest
                    val posters = sources.servers?.takeIf { ref.kind != MediaKind.GAME }?.shelfPoster(ref)
                    (posters ?: flowOf(null)).collectLatest { poster ->
                        value = null
                        val wiki = request.wikiId
                        val fallback = poster ?: if (wiki != null && ProviderId.WIKIDATA in enabled) {
                            optionalCover { sources.covers.fetch(ref) { sources.service.wikiPreview(wiki) } }
                        } else null
                        if (fallback != null) optionalCover { preview(fallback) }
                    }
                }
            }
        }.value
    }
}

@Composable
internal fun LocalizeSteamPoster(sources: EntrySources, ref: MediaRef, bitmap: ImageBitmap?) {
    if (LocalSearchPreview.current) return
    val data = LocalAppearance.current?.data ?: return
    val language = preferredMetadataLanguage()
    val batch = sources.store.coverBatch ?: return
    val online = data.autoCovers && ProviderId.STEAM in data[MediaKind.GAME]
    LaunchedEffect(sources, ref, language, online, bitmap) {
        delay(200)
        optionalCover {
            sources.covers.fetch(ref) {
                batch.localizeSteam(ref, language, sources.service.takeIf { online }) { CoverDecoder().decode(it) }
            }
        }
    }
}

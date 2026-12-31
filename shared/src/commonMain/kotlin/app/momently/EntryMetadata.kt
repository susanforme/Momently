package app.momently

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withPermit
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.momently.data.providers.OnlineMetadata
import app.momently.data.servers.ManagedServers
import app.momently.media.*
import app.momently.resources.Res
import app.momently.resources.metadata_file_failed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource

internal class EntrySources(
    val store: EnrichmentStore,
    val service: MetadataService,
    val files: BackupFiles,
    val servers: ManagedServers? = null,
) {
    val covers = CoverQueue()
    val steamNames = SteamTitleLookup(store, service)
}

internal val LocalSources = staticCompositionLocalOf<EntrySources> { error("Missing metadata context") }

@Composable
internal fun WithMetadata(
    store: EnrichmentStore, files: BackupFiles, vault: app.momently.data.servers.TokenVault? = null,
    servers: ManagedServers? = null, content: @Composable () -> Unit,
) {
    val service = remember(vault) { OnlineMetadata(vault) }
    DisposableEffect(service) { onDispose { service.close() } }
    val sources = remember(store, files, service, servers) { EntrySources(store, service, files, servers) }
    val appearance = LocalAppearance.current ?: rememberAppearance()
    val fonts = rememberFontSettings(appearance.store, files)
    CompositionLocalProvider(LocalSources provides sources, LocalAppearance provides appearance, LocalFonts provides fonts) {
        MaintainSteamIcons()
        MomentlyTheme(content = content)
    }
}

@Composable
internal fun EntryMetadata(kind: MediaKind, id: String, title: String, request: MetadataRequest? = null) {
    val sources = LocalSources.current
    val images = remember(kind, id, sources) { CheckedImages(sources.service) }
    val ref = MediaRef(kind, id)
    CompositionLocalProvider(LocalDecoder provides images.decoder) {
        MetadataPanel(ref, title, sources.store, images, sources.files::saveImage, request) {
            sources.files.openImage()?.let { images.decoder.localFile(it) }
        }
    }
}

private class CheckedImages(private val remote: MetadataService) : MetadataService by remote {
    val decoder = CoverDecoder()

    override suspend fun download(source: ArtworkSource, url: String): Artwork {
        val cover = remote.download(source, url)
        decoder.decode(cover)
        return cover
    }
}

internal val LocalDecoder = staticCompositionLocalOf<CoverDecoder?> { null }

// Share a single decoded bitmap between validation, preview and the active detail view.
// Storage may deliver a fresh byte array for exactly the same image after an insert.
internal class CoverDecoder {
    private val lock = Mutex()
    private var last: Pair<ByteArray, ImageBitmap>? = null

    suspend fun localFile(bytes: ByteArray): Artwork = withContext(Dispatchers.Default) {
        inspectArtwork(bytes).also { decode(it) }
    }

    suspend fun decode(artwork: Artwork): ImageBitmap = withContext(Dispatchers.Default) {
        val bytes = requireNotNull(artwork.bytes)
        lock.withLock {
            val previous = last
            val bitmap = if (previous != null && previous.first.contentEquals(bytes)) {
                previous.second
            } else {
                inspectArtwork(bytes)
                bytes.decodeToImageBitmap()
            }
            require(bitmap.width == artwork.width && bitmap.height == artwork.height)
            last = bytes to bitmap
            bitmap
        }
    }
}

@Composable
internal fun CoverImage(artwork: Artwork, description: String, modifier: Modifier) = key(artwork) {
    val decoder = LocalDecoder.current ?: remember { CoverDecoder() }
    val image by produceState<Result<ImageBitmap>?>(null, artwork, decoder) {
        value = runCatching { decoder.decode(artwork) }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val bitmap = image?.getOrNull()
        when {
            image == null -> BusySpinner(Modifier.size(24.dp))
            bitmap != null -> Image(bitmap, contentDescription = description, contentScale = ContentScale.Fit)
            else -> Text(stringResource(Res.string.metadata_file_failed))
        }
    }
}

// Keep a scrolling row from retaining the original multi-megapixel bitmap.
private val thumbnailSlots = kotlinx.coroutines.sync.Semaphore(2)

internal expect fun ImageBitmap.encodeThumbnail(): ByteArray

internal suspend fun Artwork.previewBytes(): ByteArray = withContext(Dispatchers.Default) {
    checkNotNull(thumbnail()).encodeThumbnail()
}

internal suspend fun Artwork.thumbnail(): ImageBitmap? {
    if (bytes == null) return null
    return withContext(Dispatchers.Default) {
        thumbnailSlots.withPermit {
            val source = CoverDecoder().decode(this@thumbnail)
            val ratio = 480f / maxOf(width, height)
            if (ratio >= 1f) return@withPermit source
            val small = ImageBitmap((width * ratio).toInt().coerceAtLeast(1), (height * ratio).toInt().coerceAtLeast(1))
            Canvas(small).drawImageRect(source, dstSize = IntSize(small.width, small.height),
                paint = Paint().apply { filterQuality = FilterQuality.Medium })
            small
        }
    }
}

internal suspend fun EnrichmentStore.decodeShelfThumbnail(ref: MediaRef, preview: Artwork?): ImageBitmap? =
    try {
        preview?.thumbnail()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Valid dimensions do not guarantee an intact payload. Retry once from the current
        // source. A missing or replaced source is checked again before the cache write.
        thumbnail(ref, refresh = true, render = Artwork::previewBytes).first()?.thumbnail()
    }

@Composable
internal fun MediaArtwork(ref: MediaRef, title: String, modifier: Modifier, automatic: Boolean = true) = key(ref) {
    if (automatic && ref.kind == MediaKind.GAME) RequestSteamTitles(ref)
    val sources = LocalSources.current
    val store = sources.store
    var missing by remember(store) { mutableStateOf(false) }
    val bitmap by produceState<ImageBitmap?>(null, store, ref) {
        try {
            store.thumbnail(ref, render = Artwork::previewBytes).collectLatest { art ->
                missing = art == null
                value = try {
                    store.decodeShelfThumbnail(ref, art)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = null
        }
    }
    if (automatic && ref.kind == MediaKind.GAME && bitmap != null) {
        LocalizeSteamPoster(sources, ref, bitmap)
    }
    val cover = bitmap ?: if (automatic && missing) missingCover(sources, ref) else null
    if (cover == null) ArtworkFallback(ref.kind, title, modifier)
    else Image(cover, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
}

package app.momently

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.momently.data.providers.OnlineMetadata
import app.momently.media.*
import app.momently.resources.Res
import app.momently.resources.metadata_file_failed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource

private class EntrySources(
    val store: EnrichmentStore,
    val service: MetadataService,
    val files: BackupFiles,
)

private val LocalSources = staticCompositionLocalOf<EntrySources> { error("Missing metadata context") }

@Composable
internal fun WithMetadata(store: EnrichmentStore, files: BackupFiles, content: @Composable () -> Unit) {
    val service = remember { OnlineMetadata() }
    DisposableEffect(service) { onDispose { service.close() } }
    val sources = remember(store, files, service) { EntrySources(store, CheckedImages(service), files) }
    CompositionLocalProvider(LocalSources provides sources) { MomentlyTheme(content) }
}

@Composable
internal fun EntryMetadata(kind: MediaKind, id: String, title: String) {
    val sources = LocalSources.current
    MetadataPanel(MediaRef(kind, id), title, sources.store, sources.service) {
        val bytes = sources.files.openImage() ?: return@MetadataPanel null
        withContext(Dispatchers.Default) {
            inspectArtwork(bytes).also { it.decodeCover() }
        }
    }
}

private class CheckedImages(private val remote: MetadataService) : MetadataService by remote {
    override suspend fun download(source: ArtworkSource, url: String): Artwork {
        val cover = remote.download(source, url)
        return withContext(Dispatchers.Default) { cover.also { it.decodeCover() } }
    }
}

private fun Artwork.decodeCover(): ImageBitmap {
    val bitmap = requireNotNull(bytes).decodeToImageBitmap()
    require(bitmap.width == width && bitmap.height == height)
    return bitmap
}

@Composable
internal fun CoverImage(artwork: Artwork, description: String, modifier: Modifier) = key(artwork) {
    val image by produceState<Result<ImageBitmap>?>(null, artwork) {
        value = withContext(Dispatchers.Default) { runCatching { artwork.decodeCover() } }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val bitmap = image?.getOrNull()
        when {
            image == null -> CircularProgressIndicator(Modifier.size(24.dp))
            bitmap != null -> Image(bitmap, contentDescription = description, contentScale = ContentScale.Fit)
            else -> Text(stringResource(Res.string.metadata_file_failed))
        }
    }
}

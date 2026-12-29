package app.momently

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.momently.media.MAX_ARTWORK_BYTES
import app.momently.resources.*
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

// Copy the native file-list value during the callback. Never parse URL, text or shell shortcut data.
internal fun droppedPath(transferable: Transferable): Path? {
    val flavor = DataFlavor.javaFileListFlavor
    if (!transferable.isDataFlavorSupported(flavor)) return null
    val files = transferable.getTransferData(flavor) as? List<*> ?: return null
    val file = files.singleOrNull() as? File ?: return null
    val path = file.toPath()
    if (!path.isAbsolute || path.fileName == null || path != path.normalize()) return null
    if (file.path.startsWith("\\\\") || file.path.startsWith("//")) return null
    if (File.separatorChar == '\\' && ':' in file.path.drop(2)) return null
    return path
}

internal suspend fun readDroppedArtwork(path: Path?): ByteArray = withContext(Dispatchers.IO) {
    requireNotNull(path)
    require(Files.isRegularFile(path, NOFOLLOW_LINKS))
    require(Files.size(path) in 1L..MAX_ARTWORK_BYTES.toLong())
    Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(MAX_ARTWORK_BYTES + 1) }
        .also { require(it.size in 1..MAX_ARTWORK_BYTES) }
}

@OptIn(ExperimentalComposeUiApi::class)
internal object DesktopArtworkDrop : ArtworkDropTarget {
    @Composable
    override fun Area(role: String, enabled: Boolean, receive: (suspend () -> ByteArray) -> Unit) {
        val latest by rememberUpdatedState(receive)
        val active by rememberUpdatedState(enabled)
        var over by remember { mutableStateOf(false) }
        val target = remember {
            object : DragAndDropTarget {
                override fun onEntered(event: DragAndDropEvent) { over = true }
                override fun onExited(event: DragAndDropEvent) { over = false }
                override fun onEnded(event: DragAndDropEvent) { over = false }

                override fun onDrop(event: DragAndDropEvent): Boolean {
                    over = false
                    if (!active) return false
                    val path = try {
                        droppedPath(event.awtTransferable)
                    } catch (_: Exception) {
                        null
                    }
                    latest { readDroppedArtwork(path) }
                    // AWT forwards this result to the source. Never authorize a move of the original.
                    return path != null && event.action == DragAndDropTransferAction.Copy
                }
            }
        }
        val hover = over && enabled
        val colors = MaterialTheme.colorScheme
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("artworkDrop")
                .dragAndDropTarget(shouldStartDragAndDrop = { active }, target = target),
            shape = PanelShape,
            border = BorderStroke(1.dp, if (hover) colors.tertiary else colors.outlineVariant),
            color = if (hover) colors.tertiaryContainer else colors.surfaceContainerLow,
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StitchIcon(Glyph.Download, Modifier.size(18.dp))
                Text(stringResource(if (hover) Res.string.art_drop_active else Res.string.art_drop, role),
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

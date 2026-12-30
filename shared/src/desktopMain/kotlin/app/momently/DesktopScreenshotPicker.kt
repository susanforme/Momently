package app.momently

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.momently.media.GamePage
import app.momently.resources.*
import java.awt.EventQueue
import java.awt.Frame
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

internal class DesktopScreenshotPicker(private val owner: Frame) : ScreenshotPicker, ScreenshotDrop {
    override val screenshotDrop: ScreenshotDrop get() = this

    override val steamFolderPicker: suspend () -> List<ScreenshotFile>? = {
        pick(steamOnly = true)?.filter { it.steamAppId != null }
    }

    override suspend fun pickScreenshots() = pick(steamOnly = false)

    private suspend fun pick(steamOnly: Boolean): List<ScreenshotFile>? {
        val roots = suspendCancellableCoroutine<List<Path>?> { result ->
            EventQueue.invokeLater {
                if (!result.isActive) return@invokeLater
                result.resumeWith(runCatching {
                    if (!owner.isShowing) return@runCatching null
                    val picker = JFileChooser().apply {
                        isMultiSelectionEnabled = true
                        fileSelectionMode = if (steamOnly) JFileChooser.DIRECTORIES_ONLY else JFileChooser.FILES_AND_DIRECTORIES
                        if (!steamOnly) fileFilter = FileNameExtensionFilter("PNG, JPEG", "png", "jpg", "jpeg")
                    }
                    result.invokeOnCancellation { EventQueue.invokeLater { picker.cancelSelection() } }
                    if (picker.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION)
                        picker.selectedFiles.map { it.toPath() } else null
                })
            }
        } ?: return null
        return desktopScreenshotFiles(roots)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    override fun Area(enabled: Boolean, receive: (suspend () -> List<ScreenshotFile>) -> Unit) {
        val active by rememberUpdatedState(enabled)
        val latest by rememberUpdatedState(receive)
        var over by remember { mutableStateOf(false) }
        val target = remember {
            object : DragAndDropTarget {
                override fun onEntered(event: DragAndDropEvent) { over = true }
                override fun onExited(event: DragAndDropEvent) { over = false }
                override fun onEnded(event: DragAndDropEvent) { over = false }
                override fun onDrop(event: DragAndDropEvent): Boolean {
                    over = false
                    if (!active) return false
                    val roots = runCatching {
                        val value = event.awtTransferable.getTransferData(DataFlavor.javaFileListFlavor) as List<*>
                        value.map { (it as File).toPath() }
                    }.getOrNull() ?: return false
                    latest { desktopScreenshotFiles(roots) }
                    // Never authorize the source to move or delete user files.
                    return event.action == DragAndDropTransferAction.Copy
                }
            }
        }
        val colors = MaterialTheme.colorScheme
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("shotDrop")
                .dragAndDropTarget(shouldStartDragAndDrop = { active }, target = target),
            color = if (over) colors.tertiaryContainer else colors.surfaceContainerLow,
            shape = PanelShape, border = BorderStroke(1.dp, colors.outlineVariant),
        ) {
            Text(stringResource(Res.string.shot_drop), Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

internal fun steamScreenshotAppId(path: Path): String? {
    val folder = path.parent ?: return null
    if (!folder.fileName?.toString().equals("screenshots", true)) return null
    val app = folder.parent ?: return null
    val remote = app.parent ?: return null
    if (!remote.fileName?.toString().equals("remote", true) || remote.parent?.fileName.toString() != "760") return null
    return GamePage.Steam.resolve(app.fileName.toString())?.externalId
}

private fun requireLocalPath(path: Path) {
    require(path.isAbsolute && path.fileName != null && path == path.normalize())
    require(!path.toString().startsWith("\\\\") && !path.toString().startsWith("//"))
    require(File.separatorChar != '\\' || ':' !in path.toString().drop(2))
    require(generateSequence(path) { it.parent }.none { Files.isSymbolicLink(it) })
}

internal suspend fun desktopScreenshotFiles(roots: List<Path>): List<ScreenshotFile> = withContext(Dispatchers.IO) {
    val files = linkedSetOf<Path>()
    for (root in roots.distinct()) {
        requireLocalPath(root)
        Files.walk(root).use { stream ->
            for (path in stream.iterator()) {
                ensureActive()
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) continue
                val folder = path.parent
                if (folder.fileName?.toString().equals("thumbnails", true) &&
                    folder.parent?.fileName.toString().equals("screenshots", true)) continue
                if (path.fileName.toString().substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png")) {
                    files.add(path)
                }
            }
        }
    }
    files.sorted().map { path ->
        ScreenshotFile(path.fileName.toString(), steamScreenshotAppId(path)) {
            withContext(Dispatchers.IO) {
                requireLocalPath(path)
                readDroppedArtwork(path)
            }
        }
    }
}

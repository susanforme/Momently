package app.momently

import app.momently.media.*
import java.awt.EventQueue
import java.awt.Frame
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import javax.swing.JFileChooser
import kotlinx.coroutines.*

internal suspend fun selectStoreFolder(
    owner: Frame, store: GameStore, read: suspend (String) -> StoreBatch,
): StoreFolderResult? {
    val root = if (store == GameStore.EPIC) System.getenv("ProgramData")
        ?.let { Path.of(it, "Epic", "EpicGamesLauncher", "Data", "Manifests") } else null
    val folder = chooseStoreDirectory(owner, root) ?: return null
    return StoreFolderResult(readStoreFolder(folder, store, read), folder.toString())
}

// Suggest a directory only after a user requests the import. Never remember or scan it automatically.
internal suspend fun chooseHeroicDirectory(owner: Frame): Path? {
    val suggested = withContext(Dispatchers.IO) {
        val home = Path.of(System.getProperty("user.home"))
        val candidates = when {
            System.getProperty("os.name").startsWith("Windows") ->
                listOfNotNull(System.getenv("APPDATA")?.let { Path.of(it, "heroic") })
            System.getProperty("os.name").startsWith("Mac") ->
                listOf(home.resolve("Library/Application Support/heroic"))
            else -> listOfNotNull(
                System.getenv("XDG_CONFIG_HOME")?.let { Path.of(it, "heroic") },
                home.resolve(".config/heroic"),
                home.resolve(".var/app/com.heroicgameslauncher.hgl/config/heroic"),
            )
        }
        candidates.firstOrNull { Files.isDirectory(it, NOFOLLOW_LINKS) }
    }
    return chooseStoreDirectory(owner, suggested)
}

internal suspend fun chooseStoreDirectory(owner: Frame, root: Path?): Path? =
    suspendCancellableCoroutine { result ->
        EventQueue.invokeLater {
            if (!result.isActive) return@invokeLater
            result.resumeWith(runCatching {
                val picker = JFileChooser(root?.toFile()).apply {
                    fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                    isAcceptAllFileFilterUsed = false
                }
                result.invokeOnCancellation { EventQueue.invokeLater { picker.cancelSelection() } }
                if (picker.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) picker.selectedFile.toPath() else null
            })
        }
    }

internal suspend fun readStoreFolder(
    directory: Path, store: GameStore, read: suspend (String) -> StoreBatch,
): StoreBatch = withContext(Dispatchers.IO) {
    val names = if (store == GameStore.STEAM) Regex("""appmanifest_[0-9]+\.acf""", RegexOption.IGNORE_CASE)
        else Regex("""[^/\\]+\.item""", RegexOption.IGNORE_CASE)
    val games = mutableListOf<StoreGame>()
    var skipped = 0
    var total = 0L
    Files.newDirectoryStream(directory).use { stream ->
        for (file in stream) {
            ensureActive()
            if (!names.matches(file.fileName.toString()) || !Files.isRegularFile(file, NOFOLLOW_LINKS)) continue
            require(games.size + skipped < 20_000 && total < 128L * 1024 * 1024)
            try {
                val bytes = Files.newInputStream(file, NOFOLLOW_LINKS).use { it.readNBytes(1024 * 1024 + 1) }
                total += bytes.size
                require(bytes.size <= 1024 * 1024)
                val text = bytes.decodeToString(throwOnInvalidSequence = true)
                if (store == GameStore.STEAM) require(text.trimStart().startsWith("\"AppState\""))
                else require(text.trimStart().removePrefix("\uFEFF").trimStart().startsWith("{"))
                val game = read(text).games.single()
                if (store == GameStore.STEAM) require(
                    file.fileName.toString().equals("appmanifest_${game.externalId}.acf", ignoreCase = true)
                )
                games.add(game)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { skipped++ }
        }
    }
    StoreBatch(games, skipped)
}

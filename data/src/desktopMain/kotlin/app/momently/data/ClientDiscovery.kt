package app.momently.data

import java.io.File
import kotlinx.coroutines.*

/** Only invoked after the user requests a scan. No directory path leaves this device. */
suspend fun scanDesktopProgress(platform: PlatformSource, root: File?, language: String): ClientScan =
    withContext(Dispatchers.IO) {
        val rows = mutableListOf<PlatformSnapshot>()
        var incomplete = false
        fun collect(read: () -> List<PlatformSnapshot>) {
            ensureActive()
            try {
                for (row in read()) {
                    ensureActive()
                    if (rows.size >= 20_000) {
                        incomplete = true
                        break
                    }
                    try {
                        row.validate()
                        require(row.platform == platform)
                        rows += row
                    } catch (_: IllegalArgumentException) {
                        incomplete = true
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { incomplete = true }
        }
        when (platform) {
            PlatformSource.STEAM -> collect { scanLocalSteam(root, language) }
            PlatformSource.SWITCH -> collect { scanLocalSwitch(root) }
            PlatformSource.PSN, PlatformSource.EPIC, PlatformSource.GOG -> {
                if (platform == PlatformSource.EPIC) collect { scanLocalEpic(root) }
                if (platform == PlatformSource.PSN) collect { scanLocalPs3(root) }
                collect { scanLocalGalaxy(platform, root) }
                collect { scanLocalPlaynite(platform, root) }
            }
        }
        ClientScan(rows, incomplete)
    }

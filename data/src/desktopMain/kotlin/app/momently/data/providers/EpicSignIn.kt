package app.momently.data.providers

import app.momently.media.ProviderBusyException
import app.momently.media.StoreBatch
import app.momently.media.StoreSignInCancelledException
import app.momently.media.StoreSignInUnavailableException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.deleteRecursively
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun epicSignIn(): StoreBatch =
    EpicSignIn(Path.of(System.getProperty("user.home"))).load()

/** A dedicated interpreter avoids searching PATH, launcher profiles or a project working directory. */
internal class EpicSignIn(
    private val home: Path,
    private val start: (ProcessBuilder) -> Process = { it.start() },
) {
    private fun interpreter(): Path {
        val environment = home.resolve(".momently/epic")
        val windows = home.fileSystem.separator == "\\"
        val python = environment.resolve(if (windows) "Scripts/python.exe" else "bin/python")
        // Unix venv executables are normally symlinks to the base interpreter.
        if (!home.isAbsolute || home != home.normalize() || home.toString().replace('\\', '/').startsWith("//") ||
            !Files.isDirectory(environment.parent, NOFOLLOW_LINKS) || !Files.isDirectory(environment, NOFOLLOW_LINKS) ||
            !Files.isDirectory(python.parent, NOFOLLOW_LINKS) ||
            !Files.isRegularFile(environment.resolve("pyvenv.cfg"), NOFOLLOW_LINKS) ||
            !Files.isRegularFile(python) || !Files.isExecutable(python)) throw StoreSignInUnavailableException()
        return python
    }

    private fun launch(python: Path, temp: Path): Process {
        val builder = ProcessBuilder(python.toString(), "-I", "-B", "-X", "utf8", "-")
            .directory(temp.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD)
        val env = builder.environment()
        val keep = setOf("SystemRoot", "WINDIR", "DISPLAY", "XAUTHORITY", "WAYLAND_DISPLAY",
            "XDG_RUNTIME_DIR", "DBUS_SESSION_BUS_ADDRESS", "LANG", "LC_CTYPE")
        env.keys.retainAll(keep)
        val root = temp.toString()
        for (key in listOf("HOME", "USERPROFILE", "APPDATA", "LOCALAPPDATA", "TMPDIR", "TEMP", "TMP",
            "XDG_CONFIG_HOME", "XDG_CACHE_HOME", "XDG_DATA_HOME", "LEGENDARY_CONFIG_PATH")) {
            env[key] = root
        }
        return try {
            start(builder)
        } catch (_: java.io.IOException) {
            throw StoreSignInUnavailableException()
        }
    }

    private suspend fun exchange(python: Path, temp: Path) = coroutineScope {
        val script = checkNotNull(EpicSignIn::class.java.getResourceAsStream("epic_sign_in.py")).use { it.readBytes() }
        val child = launch(python, temp)
        try {
            // Drain concurrently so a library bigger than the OS pipe buffer cannot block exit.
            val output = async {
                child.inputStream.use {
                    val limit = 16 * 1024 * 1024
                    it.readNBytes(limit + 1).also { bytes -> check(bytes.size <= limit) }
                }
            }
            val input = async { child.outputStream.use { it.write(script) } }
            val status = runInterruptible { child.waitFor() }
            input.await()
            val bytes = output.await()
            when (status) {
                0 -> parseEpicAccount(bytes.decodeToString(throwOnInvalidSequence = true))
                2 -> throw StoreSignInUnavailableException()
                3 -> throw StoreSignInCancelledException()
                5 -> throw ProviderBusyException()
                else -> error("Epic unavailable")
            }
        } finally {
            if (child.isAlive) child.destroyForcibly().waitFor(2, TimeUnit.SECONDS)
        }
    }

    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    suspend fun load(): StoreBatch = withContext(Dispatchers.IO) {
        try {
            val python = interpreter()
            val temp = Files.createTempDirectory("momently-epic-")
            try {
                withTimeoutOrNull(600_000) { exchange(python, temp) } ?: error("Epic timeout")
            } finally {
                temp.deleteRecursively()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (missing: StoreSignInUnavailableException) {
            throw missing
        } catch (closed: StoreSignInCancelledException) {
            throw closed
        } catch (busy: ProviderBusyException) {
            throw busy
        } catch (_: Exception) {
            // Never propagate parser output, local paths or child diagnostics.
            error("Epic sign-in failed")
        }
    }
}

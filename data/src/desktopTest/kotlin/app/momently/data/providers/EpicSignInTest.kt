package app.momently.data.providers

import app.momently.media.ProviderBusyException
import app.momently.media.StoreSignInCancelledException
import app.momently.media.StoreSignInUnavailableException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class EpicSignInTest {
    private class Helper(
        val status: Int, val reply: String = "",
    ) : Process() {
        val script = ByteArrayOutputStream()
        override fun getInputStream() = reply.byteInputStream()
        override fun getOutputStream() = script
        override fun getErrorStream(): InputStream = error("No diagnostic stream")
        override fun waitFor() = status
        override fun exitValue() = status
        override fun destroy() = Unit
    }

    private fun fixture(check: suspend (Path, Path) -> Unit) = runBlocking {
        val home = Files.createTempDirectory("epic sign-in ;")
        try {
            val venv = Files.createDirectories(home.resolve(".momently/epic"))
            Files.createFile(venv.resolve("pyvenv.cfg"))
            val python = venv.resolve(if (home.fileSystem.separator == "\\") "Scripts/python.exe" else "bin/python")
            Files.createDirectory(python.parent)
            Files.createFile(python).toFile().setExecutable(true)
            check(home, python)
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test fun launchesOnlyTheIsolatedVenvAndCleansTemporaryProfiles() = fixture { home, executable ->
        val child = Helper(0, """{"accountId":"0123456789abcdef0123456789abcdef",
            "games":[{"namespace":"space","catalogItemId":"id","title":"Example","artifactId":"app"}],
            "playtime":[{"artifactId":"app","totalTime":600}]}""")
        lateinit var scratch: Path
        val result = EpicSignIn(home) { builder ->
            scratch = builder.directory().toPath()
            assertEquals(listOf(executable.toString(), "-I", "-B", "-X", "utf8", "-"), builder.command())
            assertEquals(ProcessBuilder.Redirect.DISCARD, builder.redirectError())
            val env = builder.environment()
            assertEquals(scratch.toString(), env["HOME"])
            assertEquals(scratch.toString(), env["LEGENDARY_CONFIG_PATH"])
            assertTrue(env.keys.none { it in setOf("PATH", "PYTHONPATH", "HTTP_PROXY", "HTTPS_PROXY", "LD_PRELOAD") })
            Files.writeString(scratch.resolve("profile"), "fixture")
            child
        }.load()
        assertEquals(10L, result.games.single().minutes)
        assertTrue(child.script.toString(Charsets.UTF_8).contains("do_webview_login"))
        assertTrue(Files.notExists(scratch))
    }

    @Test fun dependencyAndCancellationStatesDoNotExposeSubprocessOutput() = fixture { home, python ->
        suspend fun signIn(code: Int) = EpicSignIn(home) { Helper(code, "private diagnostic") }.load()
        assertFailsWith<StoreSignInUnavailableException> { signIn(2) }
        assertFailsWith<StoreSignInCancelledException> { signIn(3) }
        assertFailsWith<ProviderBusyException> { signIn(5) }
        for (code in listOf(0, 4)) {
            val error = assertFailsWith<IllegalStateException> { signIn(code) }
            assertFalse(error.stackTraceToString().contains("private diagnostic"))
        }
        Files.delete(python)
        assertFailsWith<StoreSignInUnavailableException> { EpicSignIn(home) { fail("No PATH fallback") }.load() }
    }

    @Test fun cancellingKillsThePendingWindowAndRemovesTheProfile() = fixture { home, _ ->
        val java = Path.of(System.getProperty("java.home"), "bin",
            if (home.fileSystem.separator == "\\") "java.exe" else "java")
        val classpath = listOf(EpicWindowProbe::class.java, Unit::class.java).joinToString(File.pathSeparator) {
            Path.of(it.protectionDomain.codeSource.location.toURI()).toString()
        }
        val started = CompletableDeferred<Pair<Path, Process>>()
        withTimeout(15_000) {
            val job = launch {
                EpicSignIn(home) { builder ->
                    builder.command(java.toString(), "-cp", classpath, EpicWindowProbe::class.java.name)
                        .start().also { started.complete(builder.directory().toPath() to it) }
                }.load()
            }
            val (scratch, child) = started.await()
            while (!Files.exists(scratch.resolve("ready"))) delay(25)
            job.cancelAndJoin()
            assertFalse(child.isAlive)
            assertTrue(Files.notExists(scratch))
        }
    }
}

/** Real process and pipes, with no dependency on Python or a display on CI. */
internal object EpicWindowProbe {
    @JvmStatic fun main(args: Array<String>) {
        check(System.`in`.readAllBytes().isNotEmpty())
        Files.createFile(Path.of("ready"))
        Thread.sleep(30_000)
    }
}

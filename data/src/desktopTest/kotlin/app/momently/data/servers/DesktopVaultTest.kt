package app.momently.data.servers

import app.momently.media.ServerKind
import app.momently.media.ServerProfile
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.WString
import java.io.File
import java.util.UUID
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

class DesktopVaultTest {
    @Test
    fun nativeSecretServiceRoundTripOnPrivateLinuxBus() {
        val bus = System.getenv("MOMENTLY_TEST_KEYRING")
        assumeTrue("Requires an isolated Linux keyring", Platform.isLinux() && !bus.isNullOrEmpty())
        check(bus == System.getenv("DBUS_SESSION_BUS_ADDRESS"))
        val home = File(System.getenv("HOME"))
        check(home.name.startsWith("momently-keyring.") && File(home, "data").path == System.getenv("XDG_DATA_HOME"))

        runBlocking {
            val profile = ServerProfile(
                UUID.randomUUID().toString(), ServerKind.JELLYFIN, "Temp", "https://media.invalid", "server", "user", "Alice",
            )
            val vault = platformVault()
            val first = UUID.randomUUID().toString()
            val second = UUID.randomUUID().toString()
            assertTrue(vault.read(profile) == null)
            try {
                vault.saveTmdbToken(first)
                assertEquals(first, platformVault().tmdbToken())
                vault.write(profile, first)
                assertTrue(platformVault().read(profile.copy(name = "Renamed")) == first)
                assertTrue(vault.read(profile.copy(baseUrl = "https://other.invalid")) == null)
                vault.write(profile, second)
                assertTrue(vault.read(profile) == second)
                assertEquals(first, platformVault().tmdbToken())
            } finally {
                vault.removeTmdbToken()
                vault.delete(profile)
            }
            assertNull(platformVault().tmdbToken())
            assertTrue(vault.read(profile) == null)
            vault.delete(profile)
        }
    }

    @Test
    fun credentialStructureMatchesWincredPointerAlignment() {
        val wide = Native.POINTER_SIZE == 8
        val credential = WindowsCredential()
        assertEquals(if (wide) 80 else 52, credential.size())
        val sample = "test-value"
        sample.withSecretBytes { bytes, length ->
            credential.target = WString("Momently/test")
            credential.blob = bytes
            credential.size = length
            credential.write()
            val native = credential.pointer
            assertEquals(1, native.getInt(4))
            assertEquals(length, native.getInt(if (wide) 32L else 24L))
            assertTrue(bytes == native.getPointer(if (wide) 40L else 28L))
            assertEquals(2, native.getInt(if (wide) 48L else 32L))
            val copy = WindowsCredential(native).apply { read() }
            assertEquals("Momently/test", copy.target.toString())
            assertEquals(sample, checkNotNull(copy.blob).decodeSecret(copy.size))
        }
    }

    @Test
    fun nativeSecretBuffersAreBoundedAndTerminated() {
        val sample = "a".repeat(MAX_SECRET_BYTES)
        sample.withSecretBytes { pointer, length ->
            assertEquals(0, pointer.getByte(length.toLong()).toInt())
            assertEquals(sample, pointer.decodeSecret(length))
            assertFailsWith<IllegalStateException> { pointer.decodeSecret(length + 1) }
            assertFailsWith<IllegalStateException> { pointer.decodeSecret(-1) }
        }
    }
}

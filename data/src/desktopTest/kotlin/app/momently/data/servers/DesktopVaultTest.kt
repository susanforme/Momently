package app.momently.data.servers

import com.sun.jna.Native
import kotlin.test.*

class DesktopVaultTest {
    @Test
    fun credentialStructureMatchesWincredPointerAlignment() {
        assertEquals(if (Native.POINTER_SIZE == 8) 80 else 52, WindowsCredential().size())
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

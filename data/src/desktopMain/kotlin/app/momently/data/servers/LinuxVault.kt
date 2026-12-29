package app.momently.data.servers

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference

private interface SecretService : Library {
    fun secret_password_lookupv_sync(
        schema: Pointer?, attributes: Pointer, cancellable: Pointer?, error: PointerByReference,
    ): Pointer?
    fun secret_password_storev_sync(
        schema: Pointer?, attributes: Pointer, collection: String?, label: String, password: Pointer,
        cancellable: Pointer?, error: PointerByReference,
    ): Int
    fun secret_password_clearv_sync(
        schema: Pointer?, attributes: Pointer, cancellable: Pointer?, error: PointerByReference,
    ): Int
    fun secret_password_free(password: Pointer)
}

// libsecret's vector API avoids variadic calls. Never fall back to a file or command-line arguments.
internal class LinuxVault : VaultStore {
    private val secret = Native.load("libsecret-1.so.0", SecretService::class.java)
    private val glib = NativeLibrary.getInstance("libglib-2.0.so.0")

    private fun <T> withAttributes(key: String, block: (Pointer, PointerByReference) -> T): T {
        val free = glib.getFunction("g_free")
        val attrs = checkNotNull(glib.getFunction("g_hash_table_new_full").invokePointer(arrayOf(
            glib.getFunction("g_str_hash"), glib.getFunction("g_str_equal"), free, free,
        )))
        val error = PointerByReference()
        try {
            val copy = glib.getFunction("g_strdup")
            glib.getFunction("g_hash_table_insert").invokeInt(arrayOf(
                attrs, copy.invokePointer(arrayOf("application")), copy.invokePointer(arrayOf(VAULT_SERVICE)),
            ))
            glib.getFunction("g_hash_table_insert").invokeInt(arrayOf(
                attrs, copy.invokePointer(arrayOf("account")), copy.invokePointer(arrayOf(key)),
            ))
            return block(attrs, error).also { check(error.value == null) }
        } finally {
            glib.getFunction("g_hash_table_unref").invokeVoid(arrayOf(attrs))
            error.value?.let { glib.getFunction("g_error_free").invokeVoid(arrayOf(it)) }
        }
    }

    override fun read(key: String): String? = withAttributes(key) { attrs, error ->
        val password = secret.secret_password_lookupv_sync(null, attrs, null, error) ?: return@withAttributes null
        try {
            val length = (0..MAX_SECRET_BYTES).first { password.getByte(it.toLong()).toInt() == 0 }
            password.decodeSecret(length)
        } finally {
            secret.secret_password_free(password)
        }
    }

    override fun write(key: String, value: String) = withAttributes(key) { attrs, error ->
        value.withSecretBytes { bytes, _ ->
            check(secret.secret_password_storev_sync(null, attrs, null, "Momently", bytes, null, error) != 0)
        }
    }

    override fun delete(key: String) {
        // clearv removes only unlocked matches. Lookup first so the keyring can prompt for unlocking.
        if (read(key) == null) return
        withAttributes(key) { attrs, error ->
            check(secret.secret_password_clearv_sync(null, attrs, null, error) != 0)
        }
    }
}

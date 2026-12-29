package app.momently.data.servers

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference

private const val KEYCHAIN = "/System/Library/Frameworks/Security.framework/Security"
private const val FOUNDATION = "/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation"
private const val UTF8 = 0x08000100
private const val NOT_FOUND = -25300

private interface Security : Library {
    fun SecItemCopyMatching(query: Pointer, output: PointerByReference): Int
    fun SecItemAdd(query: Pointer, output: Pointer?): Int
    fun SecItemUpdate(query: Pointer, changes: Pointer): Int
    fun SecItemDelete(query: Pointer): Int
}

private interface CoreFoundation : Library {
    fun CFStringCreateWithCString(allocator: Pointer?, string: String, encoding: Int): Pointer?
    fun CFDictionaryCreateMutable(allocator: Pointer?, size: Long, keys: Pointer?, values: Pointer?): Pointer?
    fun CFDictionarySetValue(dictionary: Pointer, key: Pointer, value: Pointer)
    fun CFDataCreate(allocator: Pointer?, bytes: Pointer, length: Long): Pointer?
    fun CFDataGetBytePtr(data: Pointer): Pointer
    fun CFDataGetLength(data: Pointer): Long
    fun CFDataGetTypeID(): Long
    fun CFGetTypeID(data: Pointer): Long
    fun CFRelease(reference: Pointer)
}

internal class MacVault : VaultStore {
    private val security = Native.load(KEYCHAIN, Security::class.java)
    private val core = Native.load(FOUNDATION, CoreFoundation::class.java)
    private val symbols = NativeLibrary.getInstance(KEYCHAIN)
    private fun constant(name: String) = checkNotNull(symbols.getGlobalVariableAddress(name).getPointer(0))

    // Both supported macOS architectures use 64-bit CFIndex. Hold all borrowed values until the call finishes.
    private inner class Scope : AutoCloseable {
        private val owned = mutableListOf<Pointer>()
        fun own(pointer: Pointer?) = checkNotNull(pointer).also { owned += it }
        fun dictionary() = own(core.CFDictionaryCreateMutable(null, 0, null, null))
        fun set(dictionary: Pointer, key: String, value: Pointer) =
            core.CFDictionarySetValue(dictionary, constant(key), value)
        fun query(key: String) = dictionary().also {
            set(it, "kSecClass", constant("kSecClassGenericPassword"))
            set(it, "kSecAttrService", own(core.CFStringCreateWithCString(null, VAULT_SERVICE, UTF8)))
            set(it, "kSecAttrAccount", own(core.CFStringCreateWithCString(null, key, UTF8)))
        }
        override fun close() = owned.asReversed().forEach(core::CFRelease)
    }

    override fun read(key: String): String? = Scope().use { scope ->
        val query = scope.query(key)
        val yes = NativeLibrary.getInstance(FOUNDATION).getGlobalVariableAddress("kCFBooleanTrue").getPointer(0)
        scope.set(query, "kSecReturnData", yes)
        scope.set(query, "kSecMatchLimit", constant("kSecMatchLimitOne"))
        val result = PointerByReference()
        val status = security.SecItemCopyMatching(query, result)
        if (status == NOT_FOUND) return@use null
        check(status == 0)
        val data = scope.own(result.value)
        check(core.CFGetTypeID(data) == core.CFDataGetTypeID())
        val size = core.CFDataGetLength(data)
        check(size in 1L..MAX_SECRET_BYTES.toLong())
        core.CFDataGetBytePtr(data).decodeSecret(size.toInt())
    }

    override fun write(key: String, value: String) = Scope().use { scope ->
        val query = scope.query(key)
        val changes = scope.dictionary()
        val data = value.withSecretBytes { bytes, size -> scope.own(core.CFDataCreate(null, bytes, size.toLong())) }
        scope.set(changes, "kSecValueData", data)
        val status = security.SecItemUpdate(query, changes)
        if (status == NOT_FOUND) {
            scope.set(query, "kSecValueData", data)
            check(security.SecItemAdd(query, null) == 0)
        } else check(status == 0)
    }

    override fun delete(key: String) = Scope().use { scope ->
        val status = security.SecItemDelete(scope.query(key))
        check(status == 0 || status == NOT_FOUND)
    }
}

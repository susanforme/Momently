@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.momently.data.servers

import kotlinx.cinterop.*
import platform.CoreFoundation.*
import platform.Security.*

fun platformVault(): TokenVault = BoundVault { AppleVault() }

internal class AppleVault : VaultStore {
    // The query borrows its keys and values until the synchronous Security call returns.
    private fun MemScope.dictionary(): CFMutableDictionaryRef {
        val result = checkNotNull(CFDictionaryCreateMutable(null, 0, null, null))
        defer { CFRelease(result) }
        return result
    }

    private fun MemScope.string(value: String): CFStringRef {
        val result = checkNotNull(CFStringCreateWithCString(null, value, kCFStringEncodingUTF8))
        defer { CFRelease(result) }
        return result
    }

    private fun MemScope.query(key: String): CFMutableDictionaryRef {
        val query = dictionary()
        CFDictionarySetValue(query, kSecClass, kSecClassGenericPassword)
        CFDictionarySetValue(query, kSecAttrService, string(VAULT_SERVICE))
        CFDictionarySetValue(query, kSecAttrAccount, string(key))
        CFDictionarySetValue(query, kSecAttrSynchronizable, kCFBooleanFalse)
        return query
    }

    override fun read(key: String): String? = memScoped {
        val query = query(key)
        CFDictionarySetValue(query, kSecReturnData, kCFBooleanTrue)
        CFDictionarySetValue(query, kSecMatchLimit, kSecMatchLimitOne)
        val output = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(query, output.ptr)
        if (status == errSecItemNotFound) return@memScoped null
        check(status == errSecSuccess)
        val raw = checkNotNull(output.value)
        defer { CFRelease(raw) }
        check(CFGetTypeID(raw) == CFDataGetTypeID())
        val data: CFDataRef = raw.reinterpret()
        val length = CFDataGetLength(data)
        check(length in 1L..MAX_SECRET_BYTES.toLong())
        val bytes = checkNotNull(CFDataGetBytePtr(data)).readBytes(length.toInt())
        try { bytes.decodeToString(throwOnInvalidSequence = true) } finally { bytes.fill(0) }
    }

    override fun write(key: String, value: String) = memScoped {
        val bytes = value.encodeToByteArray()
        val data = try {
            bytes.usePinned {
                checkNotNull(CFDataCreate(null, it.addressOf(0).reinterpret(), bytes.size.toLong()))
            }
        } finally {
            bytes.fill(0)
        }
        defer { CFRelease(data) }
        val query = query(key)
        val attributes = dictionary()
        CFDictionarySetValue(attributes, kSecValueData, data)
        CFDictionarySetValue(attributes, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
        val status = SecItemUpdate(query, attributes)
        if (status == errSecItemNotFound) {
            CFDictionarySetValue(query, kSecValueData, data)
            CFDictionarySetValue(query, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
            check(SecItemAdd(query, null) == errSecSuccess)
        } else check(status == errSecSuccess)
    }

    override fun delete(key: String) = memScoped {
        val status = SecItemDelete(query(key))
        check(status == errSecSuccess || status == errSecItemNotFound)
    }
}

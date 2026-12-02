@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.lokalapps.sdk.core.settings

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFRetain
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSFileProtectionNone
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecInteractionNotAllowed
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitAll
import platform.Security.kSecReturnAttributes
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

internal actual fun platformSecretVault(): SecretVault = KeychainVault(installMarker = ::installMarkerFile)

internal actual val secretsDispatcher: CoroutineDispatcher = Dispatchers.IO

/**
 * The Keychain: one generic-password item per secret, its service the store's [secretsName] and its account the key.
 * Items are readable once the phone has been unlocked after a restart, also while it's locked again, so an SDK woken
 * in the background can read them; and they're for this device only, so they're in no backup and no iCloud sync.
 *
 * The Keychain outlives the app: its items stay when the app is deleted. So that deleting the app removes an SDK's
 * secrets, as on Android, the first use after an install removes every item of Core's. A file the app's deletion
 * takes with it ([installMarker], its path, or null when there's nowhere to keep it) says the install isn't new.
 */
internal class KeychainVault(private val installMarker: () -> String?) : SecretVault {
    private val lock = NSRecursiveLock()
    private var installChecked = false

    override fun read(store: String, key: String): VaultResult<String?> = locked {
        val found = copy(item(store, key) + (kSecReturnData to cfTrue()))
        when (found.status) {
            errSecSuccess -> {
                val text = (found.value as? NSData)?.let { NSString.create(data = it, encoding = NSUTF8StringEncoding) }?.toString()
                if (text != null) return@locked VaultResult.Done(text)
                // Not something Core saved: no read will ever give text.
                delete(item(store, key))
                VaultResult.Lost("not_text")
            }
            errSecItemNotFound -> VaultResult.Done(null)
            else -> failure(found.status)
        }
    }

    override fun write(store: String, key: String, value: String?): VaultResult<Unit> = locked {
        if (value == null) return@locked done(delete(item(store, key)))
        @Suppress("CAST_NEVER_SUCCEEDS")
        val data = (value as NSString).dataUsingEncoding(NSUTF8StringEncoding) ?: return@locked VaultResult.Busy("not_utf8")
        val updated = query(item(store, key)) { item -> query(mapOf(kSecValueData to data)) { SecItemUpdate(item, it) } }
        if (updated != errSecItemNotFound) return@locked done(updated)
        val added = item(store, key) + mapOf(kSecValueData to data, kSecAttrAccessible to ns(kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly))
        done(query(added) { SecItemAdd(it, null) })
    }

    override fun keys(store: String): VaultResult<Set<String>> = locked {
        attributes(ACCOUNT, mapOf(kSecAttrService to secretsName(store)))
    }

    override fun clear(store: String): VaultResult<Unit> = locked {
        done(delete(mapOf(kSecClass to ns(kSecClassGenericPassword), kSecAttrService to secretsName(store))))
    }

    /** Runs [block] once the install is known not to be new, or after its leftovers are gone. */
    private fun <T> locked(block: () -> VaultResult<T>): VaultResult<T> {
        lock.lock()
        try {
            if (!installChecked) {
                when (val leftovers = removeLeftoversOfAnEarlierInstall()) {
                    is VaultResult.Done -> installChecked = true
                    is VaultResult.Busy -> return leftovers
                    is VaultResult.Lost -> return VaultResult.Busy(leftovers.code)
                    VaultResult.Locked -> return VaultResult.Locked
                    VaultResult.NotStarted -> return VaultResult.NotStarted
                }
            }
            return block()
        } finally {
            lock.unlock()
        }
    }

    private fun removeLeftoversOfAnEarlierInstall(): VaultResult<Unit> {
        val marker = installMarker() ?: return VaultResult.Done(Unit)
        val files = NSFileManager.defaultManager
        if (files.fileExistsAtPath(marker)) return VaultResult.Done(Unit)
        val services = when (val all = attributes(SERVICE, emptyMap())) {
            is VaultResult.Done -> all.value.filter { it.startsWith(secretsName("")) }
            is VaultResult.Busy -> return all
            is VaultResult.Lost -> return VaultResult.Busy(all.code)
            VaultResult.Locked -> return VaultResult.Locked
            VaultResult.NotStarted -> return VaultResult.NotStarted
        }
        for (service in services) {
            val status = delete(mapOf(kSecClass to ns(kSecClassGenericPassword), kSecAttrService to service))
            if (status != errSecSuccess && status != errSecItemNotFound) return failure(status)
        }
        // Readable before the phone's first unlock too: a marker that couldn't be read would look like a new install.
        val protection = mapOf<Any?, Any?>(NSFileProtectionKey to NSFileProtectionNone)
        files.createDirectoryAtPath(marker.substringBeforeLast('/'), withIntermediateDirectories = true, attributes = protection, error = null)
        files.createFileAtPath(marker, contents = null, attributes = protection)
        return VaultResult.Done(Unit)
    }

    /** One attribute ([name], the Keychain's own short name for it) of every item of Core's kind that matches [filter]. */
    private fun attributes(name: String, filter: Map<CFStringRef?, Any?>): VaultResult<Set<String>> {
        val wanted = mapOf(kSecClass to ns(kSecClassGenericPassword), kSecMatchLimit to ns(kSecMatchLimitAll), kSecReturnAttributes to cfTrue())
        val found = copy(wanted + filter)
        return when (found.status) {
            errSecSuccess -> VaultResult.Done((found.value as? List<*>).orEmpty().mapNotNull { (it as? Map<*, *>)?.get(name) as? String }.toSet())
            errSecItemNotFound -> VaultResult.Done(emptySet())
            else -> failure(found.status)
        }
    }

    private fun item(store: String, key: String): Map<CFStringRef?, Any?> =
        mapOf(kSecClass to ns(kSecClassGenericPassword), kSecAttrService to secretsName(store), kSecAttrAccount to key)

    private class Found(val status: Int, val value: Any?)

    private fun copy(wanted: Map<CFStringRef?, Any?>): Found = query(wanted) { dictionary ->
        memScoped {
            val result = alloc<CFTypeRefVar>()
            val status = SecItemCopyMatching(dictionary, result.ptr)
            Found(status, if (status == errSecSuccess) CFBridgingRelease(result.value) else null)
        }
    }

    private fun delete(matching: Map<CFStringRef?, Any?>): Int = query(matching) { SecItemDelete(it) }

    private fun done(status: Int): VaultResult<Unit> =
        if (status == errSecSuccess || status == errSecItemNotFound) VaultResult.Done(Unit) else failure(status)

    /** The phone not unlocked since it restarted is its own answer; anything else may pass, so it's worth another try. */
    private fun failure(status: Int): VaultResult<Nothing> =
        if (status == errSecInteractionNotAllowed) VaultResult.Locked else VaultResult.Busy("OSStatus $status")

    private companion object {
        const val ACCOUNT = "acct"
        const val SERVICE = "svce"
    }
}

/** A Keychain query as the dictionary its functions take, released when [block] is done. */
private inline fun <T> query(pairs: Map<CFStringRef?, Any?>, block: (CFDictionaryRef?) -> T): T {
    val dictionary: CFTypeRef? = CFBridgingRetain(pairs.entries.associate { (key, value) -> ns(key) to value })
    try {
        @Suppress("UNCHECKED_CAST")
        return block(dictionary as CFDictionaryRef?)
    } finally {
        CFRelease(dictionary)
    }
}

/** A Core Foundation constant as the object a dictionary holds. */
private fun ns(constant: CFTypeRef?): Any? = CFBridgingRelease(CFRetain(constant))

/** Core Foundation's own true: the Keychain doesn't take Kotlin's Boolean for it. */
private fun cfTrue(): Any? = ns(kCFBooleanTrue)

/** Deleted with the app, kept by an app update, and brought back by a backup restored to the same phone. */
private fun installMarkerFile(): String? {
    val directory = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).firstOrNull() as? String
    return directory?.let { "$it/lokal/secrets-installed" }
}

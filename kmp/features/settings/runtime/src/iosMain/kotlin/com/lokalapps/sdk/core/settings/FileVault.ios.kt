@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.lokalapps.sdk.core.settings

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCocoaErrorDomain
import platform.Foundation.NSData
import platform.Foundation.NSDataWritingFileProtectionCompleteUntilFirstUserAuthentication
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileNoSuchFileError
import platform.Foundation.NSFileProtectionCompleteUntilFirstUserAuthentication
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSFileProtectionNone
import platform.Foundation.NSFileReadNoSuchFileError
import platform.Foundation.NSNumber
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.errno
import platform.posix.rename

/** Under Application Support, which the app's deletion takes with it. */
internal actual fun platformFileVault(): FileVault = ApplicationSupportFileVault(root = {
    NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).firstOrNull() as? String
})

/**
 * One directory per folder, at [filesPath] under [root], and one file in it per file, under its own name, as UTF-8.
 * A file is replaced whole, through a temporary file, so a crash midway leaves the old one. The temporary file's name
 * ends in [TEMPORARY_SUFFIX], which no file's name can hold, so it's never taken for a file.
 *
 * `lokal/files` is marked as excluded from backups, which covers everything in it. Files and their directories can
 * be read and written once the phone has been unlocked after a restart, also while it's locked again, whatever
 * protection the app has set for its own files.
 *
 * [root] is the path of Application Support, or null when the system gives none. One vault serves every store, and
 * one call runs at a time.
 */
internal class ApplicationSupportFileVault(private val root: () -> String?) : FileVault {
    private val lock = NSRecursiveLock()
    private val manager = NSFileManager.defaultManager

    override fun read(store: String, folder: String, name: String): FilesResult<String?> = locked {
        val path = "${directory(store, folder) ?: return@locked NO_ROOT}/$name"
        val data = tried { error -> NSData.dataWithContentsOfFile(path, options = 0u, error = error) }
        if (data.error != null) return@locked if (isMissing(data.error)) FilesResult.Done(null) else failed(data.error)
        val text = data.value?.let { NSString.create(data = it, encoding = NSUTF8StringEncoding) }?.toString()
        // Not something Core saved: no read will ever give text. The SDK can still delete it.
        if (text == null) FilesResult.Failed("not_text") else FilesResult.Done(text)
    }

    override fun write(store: String, folder: String, name: String, text: String): FilesResult<Unit> = locked {
        val directory = directory(store, folder) ?: return@locked NO_ROOT
        prepare(directory)?.let { return@locked it }
        @Suppress("CAST_NEVER_SUCCEEDS")
        val data = (text as NSString).dataUsingEncoding(NSUTF8StringEncoding) ?: return@locked FilesResult.Failed("not_utf8")
        val temporary = "$directory/$name$TEMPORARY_SUFFIX"
        val written = tried { error ->
            data.writeToFile(temporary, options = NSDataWritingFileProtectionCompleteUntilFirstUserAuthentication, error = error)
        }
        if (written.value != true) {
            manager.removeItemAtPath(temporary, error = null)
            return@locked failed(written.error)
        }
        // POSIX `rename` puts the new file in the old one's place in one step. NSFileManager's move refuses when the
        // name is taken.
        if (rename(temporary, "$directory/$name") != 0) {
            val code = errno
            manager.removeItemAtPath(temporary, error = null)
            return@locked FilesResult.Failed("errno $code")
        }
        FilesResult.Done(Unit)
    }

    override fun delete(store: String, folder: String, name: String): FilesResult<Unit> = locked {
        val directory = directory(store, folder) ?: return@locked NO_ROOT
        // What a write that was cut short left behind goes too. It's no file of the SDK's, so it's fine if it stays.
        manager.removeItemAtPath("$directory/$name$TEMPORARY_SUFFIX", error = null)
        remove("$directory/$name")
    }

    override fun names(store: String, folder: String): FilesResult<Set<String>> = locked {
        val directory = directory(store, folder) ?: return@locked NO_ROOT
        val listed = tried { error -> manager.contentsOfDirectoryAtPath(directory, error = error) }
        val entries = listed.value ?: return@locked if (isMissing(listed.error)) FilesResult.Done(emptySet()) else failed(listed.error)
        FilesResult.Done(entries.filterIsInstance<String>().filter { isFileName(it) && isFile("$directory/$it") }.toSet())
    }

    /** The folder's directory goes whole, with what a write that was cut short left in it. The next write makes it again. */
    override fun clear(store: String, folder: String): FilesResult<Unit> = locked {
        remove(directory(store, folder) ?: return@locked NO_ROOT)
    }

    private fun <T> locked(block: () -> FilesResult<T>): FilesResult<T> {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    private fun directory(store: String, folder: String): String? = root()?.let { "$it/${filesPath(store, folder)}" }

    /**
     * Makes [directory], a folder's, when it isn't there, and says what went wrong, or null. `lokal/files` is marked as
     * excluded from backups before any folder is made in it, so no file is ever saved in an unmarked one.
     */
    private fun prepare(directory: String): FilesResult.Failed? {
        if (isDirectory(directory)) return null
        val files = directory.substringBeforeLast('/').substringBeforeLast('/')
        // `lokal` itself as the secrets' install marker makes it, so that whichever comes first, the marker in it can
        // be read before the phone's first unlock.
        val open = mapOf<Any?, Any?>(NSFileProtectionKey to NSFileProtectionNone)
        manager.createDirectoryAtPath(files.substringBeforeLast('/'), withIntermediateDirectories = true, attributes = open, error = null)
        val afterFirstUnlock = mapOf<Any?, Any?>(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication)
        val made = tried { error -> manager.createDirectoryAtPath(files, withIntermediateDirectories = true, attributes = afterFirstUnlock, error = error) }
        if (made.value != true) return failed(made.error)
        val excluded = tried { error ->
            NSURL.fileURLWithPath(files, isDirectory = true).setResourceValue(NSNumber(bool = true), forKey = NSURLIsExcludedFromBackupKey, error = error)
        }
        if (excluded.value != true) return failed(excluded.error)
        val folder = tried { error -> manager.createDirectoryAtPath(directory, withIntermediateDirectories = true, attributes = afterFirstUnlock, error = error) }
        return if (folder.value == true) null else failed(folder.error)
    }

    /** Removes what's at [path]. Nothing there is fine. */
    private fun remove(path: String): FilesResult<Unit> {
        val removed = tried { error -> manager.removeItemAtPath(path, error = error) }
        return if (removed.value == true || isMissing(removed.error)) FilesResult.Done(Unit) else failed(removed.error)
    }

    private fun isFile(path: String): Boolean = exists(path) == false
    private fun isDirectory(path: String): Boolean = exists(path) == true

    /** Whether what's at [path] is a directory, or null when nothing is there. */
    private fun exists(path: String): Boolean? = memScoped {
        val isDirectory = alloc<BooleanVar>()
        if (manager.fileExistsAtPath(path, isDirectory = isDirectory.ptr)) isDirectory.value else null
    }

    private class Tried<T>(val value: T?, val error: NSError?)

    /** Runs one of Foundation's calls that give their error through a pointer. */
    private fun <T> tried(call: (kotlinx.cinterop.CPointer<ObjCObjectVar<NSError?>>) -> T?): Tried<T> = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        val value = call(error.ptr)
        Tried(value, error.value)
    }

    private fun isMissing(error: NSError?): Boolean = error != null && error.domain == NSCocoaErrorDomain &&
        (error.code == NSFileReadNoSuchFileError || error.code == NSFileNoSuchFileError)

    /** Every NSError is of the one class, so its domain and code say what a class name says on Android. */
    private fun failed(error: NSError?): FilesResult.Failed =
        FilesResult.Failed(if (error == null) "unknown" else "${error.domain} ${error.code}")

    private companion object {
        const val TEMPORARY_SUFFIX = "~"
        val NO_ROOT = FilesResult.Failed("no_application_support")
    }
}

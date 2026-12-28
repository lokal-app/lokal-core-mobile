@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.lokalapps.sdk.core.settings

/**
 * Small text files an SDK keeps across app restarts, such as a report that waits to be uploaded. A file is written and
 * read whole, as text: keep one under about a megabyte. Files are kept in folders. A folder and a file each have a
 * name of 1 to 100 letters, digits, `.`, `-` or `_`. Any thread; every function suspends while it reads or writes.
 *
 * The files aren't encrypted: a secret goes in [SdkSecrets]. They're kept on this device only and never in a backup,
 * and deleting the app removes them. On iOS they can be read and written once the phone has been unlocked after a
 * restart, also while it's locked again.
 *
 * Nothing here limits how many files a folder holds or how long one stays. Those are the SDK's own rules: it lists a
 * folder with [names] and deletes what it no longer needs.
 *
 * For SDKs only, and each SDK has its own files, as with [SdkSettings]: the producer compiler plugin gives these calls
 * the SDK's ID. No SDK reaches another's, and a call from code the plugin didn't build fails.
 */
@OptIn(CompilerSettingsApi::class)
object SdkFiles {
    /** The file called [name] in [folder]. */
    suspend fun read(folder: String, name: String): SdkFile = notAnSdk()

    /**
     * Saves [text] as the file called [name] in [folder], in place of what was there. False when it wasn't saved,
     * because storage can't be written right now: what was there before stays.
     */
    suspend fun write(folder: String, name: String, text: String): Boolean = notAnSdk()

    /** Removes the file called [name] from [folder]. True when it's gone, also when it was never there. */
    suspend fun delete(folder: String, name: String): Boolean = notAnSdk()

    /** The names of the files in [folder]. Empty when storage can't be read. */
    suspend fun names(folder: String): Set<String> = notAnSdk()

    /** Removes every file in [folder]. False when storage can't be written right now. The SDK's other folders stay. */
    suspend fun clear(folder: String): Boolean = notAnSdk()

    // Public binary entry points for compiled SDKs: the compiler plugin turns each call above into the one below.
    @CompilerSettingsApi suspend fun readFromSdk(sdkId: String, folder: String, name: String): SdkFile =
        files.read(checked(sdkId, "a store"), checked(folder, "a folder"), checked(name, "a file"))
    @CompilerSettingsApi suspend fun writeFromSdk(sdkId: String, folder: String, name: String, text: String): Boolean =
        files.write(checked(sdkId, "a store"), checked(folder, "a folder"), checked(name, "a file"), text)
    @CompilerSettingsApi suspend fun deleteFromSdk(sdkId: String, folder: String, name: String): Boolean =
        files.delete(checked(sdkId, "a store"), checked(folder, "a folder"), checked(name, "a file"))
    @CompilerSettingsApi suspend fun namesFromSdk(sdkId: String, folder: String): Set<String> =
        files.names(checked(sdkId, "a store"), checked(folder, "a folder"))
    @CompilerSettingsApi suspend fun clearFromSdk(sdkId: String, folder: String): Boolean =
        files.clear(checked(sdkId, "a store"), checked(folder, "a folder"))

    /**
     * Keeps files in memory from now on, for this run, in place of the phone's storage: for tests. Call it again for
     * no files.
     */
    @SettingsToolingApi
    fun keepInMemory() { files = FileStore(MemoryFileVault(), secretsDispatcher.limitedParallelism(1)) }

    private fun checked(part: String, what: String): String = part.also {
        require(isFileName(it)) { "\"$it\" can't name $what: use 1 to 100 letters, digits, '.', '-' or '_', and not \".\" or \"..\"." }
    }

    private fun notAnSdk(): Nothing = error(
        "SdkFiles is for SDKs built with Lokal Core's producer plugin, which gives each SDK its own files. " +
            "This call wasn't built by it. An app keeps its own files in its own directories.",
    )
}

/** What reading a file gave. */
sealed class SdkFile {
    /** The file's [text]. */
    class Found(val text: String) : SdkFile() {
        // Never the text: it can be long, and a result that ends up in a log line mustn't carry it there.
        override fun toString() = "Found(${text.length} chars)"
    }

    /** There's no file of that name: it never was saved, or it was deleted. */
    data object NotStored : SdkFile()

    /** Storage can't be read right now. The file may still be there, so ask again later. */
    data object Unavailable : SdkFile()

    /** The text when the file was [Found], else null. */
    val textOrNull: String? get() = (this as? Found)?.text
}

/**
 * Whether [name] can be a part of a file's path: a store's name, a folder's or a file's. The rule is a store name's
 * ([requireStoreName]), and `.` and `..` are out, since a path would take them for a directory.
 */
internal fun isFileName(name: String): Boolean = STORE_NAME.matches(name) && name != "." && name != ".."

/**
 * Where the files of [store]'s [folder] are kept: this directory, each file in it under its own name. It's under the
 * app's no-backup directory on Android and under Application Support on iOS. Never change it: an app update would
 * lose the files its users have.
 */
internal fun filesPath(store: String, folder: String): String = "lokal/files/$store/$folder"

package com.lokalapps.sdk.core.settings

import com.lokalapps.sdk.core.logging.Log
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What a platform's file storage answered. */
internal sealed class FilesResult<out T> {
    class Done<T>(val value: T) : FilesResult<T>()

    /** The file system refused. [error] names what it said: the exception's class on Android, the error's domain and code on iOS. */
    class Failed(val error: String) : FilesResult<Nothing>()

    /** Android only: Core's startup hook hasn't run, so there's no app to keep files for. */
    data object NotStarted : FilesResult<Nothing>()
}

/** A platform's file storage. Each function blocks while it works. */
internal interface FileVault {
    /** The file's text, or null when there's no such file. */
    fun read(store: String, folder: String, name: String): FilesResult<String?>
    /** Saves [text] in place of what was there. A failed write leaves the old file. */
    fun write(store: String, folder: String, name: String, text: String): FilesResult<Unit>
    /** Done also when there was no such file. */
    fun delete(store: String, folder: String, name: String): FilesResult<Unit>
    /** The files' names. Never a file that is still being written. */
    fun names(store: String, folder: String): FilesResult<Set<String>>
    /** Removes every file of [folder], and no other folder's. */
    fun clear(store: String, folder: String): FilesResult<Unit>
}

/** Each platform's storage. */
internal expect fun platformFileVault(): FileVault

/** What [SdkFiles] uses. Tests and [SdkFiles.keepInMemory] replace it. */
@Volatile internal var files: FileStore = FileStore(platformFileVault(), secretsDispatcher)

/**
 * [vault] with what every platform needs around it: off the caller's thread, and each kind of trouble reported once
 * per run as a non-fatal of its own. A report names the store and the error, never a file's text.
 */
internal class FileStore(private val vault: FileVault, private val dispatcher: CoroutineDispatcher) {
    private val reported = mutableSetOf<String>()
    private val reportedLock = Mutex()

    suspend fun read(store: String, folder: String, name: String): SdkFile =
        when (val result = attempt(store) { vault.read(store, folder, name) }) {
            is FilesResult.Done -> result.value?.let { SdkFile.Found(it) } ?: SdkFile.NotStored
            else -> SdkFile.Unavailable
        }

    suspend fun write(store: String, folder: String, name: String, text: String): Boolean =
        attempt(store) { vault.write(store, folder, name, text) } is FilesResult.Done

    suspend fun delete(store: String, folder: String, name: String): Boolean =
        attempt(store) { vault.delete(store, folder, name) } is FilesResult.Done

    suspend fun names(store: String, folder: String): Set<String> =
        (attempt(store) { vault.names(store, folder) } as? FilesResult.Done)?.value.orEmpty()

    suspend fun clear(store: String, folder: String): Boolean = attempt(store) { vault.clear(store, folder) } is FilesResult.Done

    /** Runs [operation] and reports what went wrong. */
    private suspend fun <T> attempt(store: String, operation: () -> FilesResult<T>): FilesResult<T> = withContext(dispatcher) {
        val result = operation()
        when (result) {
            is FilesResult.Done -> Unit
            is FilesResult.Failed -> report(FILES_UNAVAILABLE_EVENT, mapOf("store" to store, "error" to result.error)) {
                "SdkFiles: the file system refused (${result.error}); $store's files can't be read or saved right now"
            }
            FilesResult.NotStarted -> report(NOT_STARTED_EVENT, mapOf("store" to store)) {
                "SdkFiles: Core's startup hook hasn't run, so $store's files can't be read or saved"
            }
        }
        result
    }

    /** Once per run for each event: an SDK may read its files often, and every later report would say the same. */
    private suspend fun report(event: String, keys: Map<String, String>, message: () -> String) {
        if (reportedLock.withLock { reported.add(event) }) Log.unexpected(event, keys, message = message) else Log.w(message = message)
    }
}

internal const val FILES_UNAVAILABLE_EVENT = "files_unavailable"

/**
 * Files kept in memory, for tests. It has no lock of its own: [SdkFiles.keepInMemory] runs it one call at a time,
 * where the platforms' vaults lock themselves.
 */
internal class MemoryFileVault : FileVault {
    private val folders = mutableMapOf<String, MutableMap<String, String>>()

    override fun read(store: String, folder: String, name: String): FilesResult<String?> =
        FilesResult.Done(folders[filesPath(store, folder)]?.get(name))

    override fun write(store: String, folder: String, name: String, text: String): FilesResult<Unit> {
        folders.getOrPut(filesPath(store, folder)) { mutableMapOf() }[name] = text
        return FilesResult.Done(Unit)
    }

    override fun delete(store: String, folder: String, name: String): FilesResult<Unit> {
        folders[filesPath(store, folder)]?.remove(name)
        return FilesResult.Done(Unit)
    }

    override fun names(store: String, folder: String): FilesResult<Set<String>> =
        FilesResult.Done(folders[filesPath(store, folder)]?.keys.orEmpty().toSet())

    override fun clear(store: String, folder: String): FilesResult<Unit> {
        folders.remove(filesPath(store, folder))
        return FilesResult.Done(Unit)
    }
}

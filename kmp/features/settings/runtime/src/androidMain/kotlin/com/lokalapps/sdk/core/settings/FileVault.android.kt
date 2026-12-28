package com.lokalapps.sdk.core.settings

import com.lokalapps.sdk.core.app.HostApp
import java.io.File
import java.io.IOException

/** Under the app's no-backup directory, which Android never copies to a backup or to another phone. */
internal actual fun platformFileVault(): FileVault = DirectoryFileVault(root = { HostApp.application?.noBackupFilesDir })

/**
 * One directory per folder, at [filesPath] under [root], and one file in it per file, under its own name, as UTF-8.
 * A file is replaced whole, through a temporary file, so a crash midway leaves the old one. The temporary file's name
 * ends in [TEMPORARY_SUFFIX], which no file's name can hold, so it's never taken for a file.
 *
 * [root] is null until Core has started. One vault serves every store, and one call runs at a time.
 */
internal class DirectoryFileVault(private val root: () -> File?) : FileVault {
    override fun read(store: String, folder: String, name: String): FilesResult<String?> = locked {
        val file = File(directory(store, folder) ?: return@locked FilesResult.NotStarted, name)
        FilesResult.Done(if (file.isFile) file.readText() else null)
    }

    override fun write(store: String, folder: String, name: String, text: String): FilesResult<Unit> = locked {
        val directory = directory(store, folder) ?: return@locked FilesResult.NotStarted
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("can't create $directory")
        val file = File(directory, name)
        val temporary = File(directory, name + TEMPORARY_SUFFIX)
        try {
            temporary.writeText(text)
        } catch (e: IOException) {
            temporary.delete()
            throw e
        }
        if (!temporary.renameTo(file)) {
            temporary.delete()
            throw IOException("can't replace $file")
        }
        FilesResult.Done(Unit)
    }

    override fun delete(store: String, folder: String, name: String): FilesResult<Unit> = locked {
        val directory = directory(store, folder) ?: return@locked FilesResult.NotStarted
        // What a write that was cut short left behind goes too. It's no file of the SDK's, so it's fine if it stays.
        File(directory, name + TEMPORARY_SUFFIX).delete()
        remove(File(directory, name))
        FilesResult.Done(Unit)
    }

    override fun names(store: String, folder: String): FilesResult<Set<String>> = locked {
        val directory = directory(store, folder) ?: return@locked FilesResult.NotStarted
        FilesResult.Done(entries(directory).filter { isFileName(it.name) && it.isFile }.map { it.name }.toSet())
    }

    override fun clear(store: String, folder: String): FilesResult<Unit> = locked {
        val directory = directory(store, folder) ?: return@locked FilesResult.NotStarted
        entries(directory).forEach { remove(it) }
        // The empty directory goes too, and it's fine if it stays: the next write makes it again.
        directory.delete()
        FilesResult.Done(Unit)
    }

    private fun <T> locked(block: () -> FilesResult<T>): FilesResult<T> = synchronized(this) {
        try {
            block()
        } catch (e: IOException) {
            FilesResult.Failed(e::class.java.simpleName)
        }
    }

    private fun directory(store: String, folder: String): File? = root()?.resolve(filesPath(store, folder))

    /** What's in [directory]; nothing when it isn't there. `File.listFiles` says null, and throws nothing, when it can't read one that is. */
    private fun entries(directory: File): List<File> =
        directory.listFiles()?.toList() ?: if (directory.exists()) throw IOException("can't list $directory") else emptyList()

    /**
     * Removes [file]. `File.delete` says false and throws nothing when it couldn't, and a file that is still there
     * mustn't be reported as removed, so that's a failure here. A file that's already gone is fine.
     */
    private fun remove(file: File) {
        if (!file.delete() && file.exists()) throw IOException("can't delete $file")
    }

    private companion object {
        const val TEMPORARY_SUFFIX = "~"
    }
}

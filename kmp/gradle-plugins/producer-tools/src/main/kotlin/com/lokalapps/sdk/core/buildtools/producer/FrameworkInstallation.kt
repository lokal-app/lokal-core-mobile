package com.lokalapps.sdk.core.buildtools.producer

import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.COPY_ATTRIBUTES
import java.nio.file.attribute.BasicFileAttributes

internal fun installFramework(
    source: Path,
    output: Path,
    copy: (Path, Path) -> Unit = ::copyFramework,
    move: (Path, Path) -> Unit = ::moveFramework,
) {
    val destination = output.toAbsolutePath().normalize()
    val parent = destination.parent
    Files.createDirectories(parent)
    // Sibling directories keep promotion on the destination filesystem.
    val staging = Files.createTempDirectory(parent, ".${destination.fileName}.staging-")
    var backupDirectory: Path? = null
    try {
        copy(source, staging)
        if (Files.exists(destination, NOFOLLOW_LINKS)) {
            backupDirectory = Files.createTempDirectory(parent, ".${destination.fileName}.backup-")
            // The child exists only once the previous output has actually been moved.
            move(destination, backupDirectory.resolve("previous"))
        }
        move(staging, destination)
    } catch (failure: Exception) {
        val previous = backupDirectory?.resolve("previous")
        if (previous != null && Files.exists(previous, NOFOLLOW_LINKS)) {
            try {
                deleteTree(destination)
                move(previous, destination)
            } catch (rollback: Exception) {
                failure.addSuppressed(rollback)
                val preserved = IOException("Framework installation failed; previous output is retained at $previous", failure)
                cleanupStaging(staging, preserved)
                throw preserved
            }
        }
        cleanupStaging(staging, failure)
        backupDirectory?.let { cleanupStaging(it, failure) }
        throw failure
    }
    backupDirectory?.let(::deleteTree)
}

private fun cleanupStaging(staging: Path, failure: Exception) {
    try {
        deleteTree(staging)
    } catch (cleanup: Exception) {
        failure.addSuppressed(cleanup)
    }
}

private fun moveFramework(source: Path, destination: Path) {
    try {
        Files.move(source, destination, ATOMIC_MOVE)
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(source, destination)
    }
}

private fun copyFramework(source: Path, destination: Path) {
    Files.walkFileTree(source, object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
            Files.createDirectories(destination.resolve(source.relativize(dir)))
            return FileVisitResult.CONTINUE
        }

        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            Files.copy(file, destination.resolve(source.relativize(file)), NOFOLLOW_LINKS, COPY_ATTRIBUTES)
            return FileVisitResult.CONTINUE
        }
    })
}

internal fun deleteTree(path: Path) {
    if (!Files.exists(path, NOFOLLOW_LINKS)) return
    // Neither failed extraction links nor links in the previous output are followed.
    Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            Files.delete(file)
            return FileVisitResult.CONTINUE
        }

        override fun postVisitDirectory(dir: Path, failure: IOException?): FileVisitResult {
            if (failure != null) throw failure
            Files.delete(dir)
            return FileVisitResult.CONTINUE
        }
    })
}

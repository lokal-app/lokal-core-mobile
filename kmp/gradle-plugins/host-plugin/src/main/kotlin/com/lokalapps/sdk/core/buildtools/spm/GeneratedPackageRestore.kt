package com.lokalapps.sdk.core.buildtools.spm

import org.gradle.api.Project
import org.gradle.language.base.plugins.LifecycleBasePlugin
import java.io.File
import java.io.Serializable

/** One file of the generated Swift package, as it was written. */
internal class GeneratedFile(val path: String, val bytes: ByteArray, val executable: Boolean) : Serializable

/** Every file under [directory], by its path from it. Empty when the folder is missing. */
internal fun generatedFilesIn(directory: File): List<GeneratedFile> =
    directory.walkTopDown().filter { it.isFile }
        .map { GeneratedFile(it.relativeTo(directory).invariantSeparatorsPath, it.readBytes(), it.canExecute()) }
        .sortedBy { it.path }.toList()

/** Writes [files] under [directory] again. A file that is there and the same is left alone. */
internal fun restoreGeneratedFiles(directory: File, files: List<GeneratedFile>) {
    files.forEach { generated ->
        val file = File(directory, generated.path)
        if (!file.isFile || !file.readBytes().contentEquals(generated.bytes)) {
            file.parentFile.mkdirs()
            file.writeBytes(generated.bytes)
        }
        if (generated.executable && !file.canExecute()) file.setExecutable(true)
    }
}

/**
 * Puts the generated Swift package back after `clean`.
 *
 * The package is written while Gradle configures, into the build folder, which Xcode's project points at. A `clean`
 * in the same command as an iOS build deletes it after it was written, and nothing would write it again until the
 * next Gradle run. So `clean` ends by writing it back. Call this after everything in the package is written.
 *
 * Only the files and their folder are kept for the task, not the project, so the configuration cache can store it.
 */
internal fun restoreGeneratedPackageAfterClean(project: Project) {
    val directory = generatedPackageDir(project)
    val files = generatedFilesIn(directory)
    project.tasks.matching { it.name == LifecycleBasePlugin.CLEAN_TASK_NAME }.configureEach { clean ->
        clean.doLast { restoreGeneratedFiles(directory, files) }
    }
}

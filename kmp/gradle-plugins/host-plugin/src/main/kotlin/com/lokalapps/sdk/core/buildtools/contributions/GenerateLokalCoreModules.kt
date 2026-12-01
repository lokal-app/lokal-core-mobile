package com.lokalapps.sdk.core.buildtools.contributions

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

/** Writes `LokalCoreModules.kt` into the host's commonMain: see [lokalCoreModulesSource]. */
@CacheableTask
abstract class GenerateLokalCoreModules : DefaultTask() {
    /** Each optional module's installer object, in the order the modules were listed. */
    @get:Input abstract val installers: ListProperty<String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction fun generate() {
        val directory = outputDirectory.get().asFile
        directory.deleteRecursively()
        val file = directory.resolve(GENERATED_MODULES_PACKAGE.replace('.', '/') + "/$GENERATED_MODULES_OBJECT.kt")
        file.parentFile.mkdirs()
        file.writeText(lokalCoreModulesSource(installers.get()))
    }
}

internal const val GENERATE_MODULES_TASK_NAME = "generateLokalCoreModules"

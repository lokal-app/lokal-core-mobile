package com.lokalapps.sdk.core.buildtools

import com.lokalapps.sdk.core.buildtools.contributions.HostRequirements
import com.lokalapps.sdk.core.buildtools.prebuild.composeResourcesPrebuildSteps
import com.lokalapps.sdk.core.buildtools.prebuild.writePrebuildDispatcher
import com.lokalapps.sdk.core.buildtools.spm.GENERATED_PACKAGE_NAME
import com.lokalapps.sdk.core.buildtools.spm.configureXCFrameworkStaging
import com.lokalapps.sdk.core.buildtools.spm.kotlinXCFrameworkPrebuildStep
import com.lokalapps.sdk.core.buildtools.spm.restoreGeneratedPackageAfterClean
import com.lokalapps.sdk.core.buildtools.spm.writePackageSwift
import com.lokalapps.sdk.core.buildtools.record.CLEAN_TASK_NAME
import com.lokalapps.sdk.core.buildtools.record.CleanIosHost
import com.lokalapps.sdk.core.buildtools.record.recordDirectories
import com.lokalapps.sdk.core.buildtools.record.syncIosHostFiles

import org.gradle.api.GradleException
import org.gradle.api.Project

/** Coordinates the existing Payment-style generators for one host umbrella. */
internal class IosHostIntegration(
    private val project: Project,
    private val configuration: IosHostConfiguration,
    private val frameworkName: String,
) {
    fun configure(requirements: HostRequirements) {
        // First, so that what the plugin added can be taken out even when the app's deployment target is refused below:
        // that failure stops every build of the project but one that runs this task alone.
        val directories = recordDirectories(project, configuration).map { it.path }
        project.tasks.register(CLEAN_TASK_NAME, CleanIosHost::class.java) { task ->
            task.group = "lokal sdk build tools"
            task.description = "Removes everything the Lokal SDK host plugin added to the app's iOS files, and its record of it."
            task.recordDirectories.set(directories)
        }
        val iosVersion = try {
            appIosVersion(project, configuration)
        } catch (refused: GradleException) {
            // A build asked only to take the plugin's additions out goes on, adding nothing. Any other stops here.
            if (onlyCleaning(project.gradle.startParameter.taskNames)) return
            throw refused
        }
        configureXCFrameworkStaging(project, frameworkName)
        val product = GENERATED_PACKAGE_NAME
        writePackageSwift(project, frameworkName, product, iosVersion, requirements.packages, requirements.sources)
        val steps = listOf(kotlinXCFrameworkPrebuildStep(project)) + composeResourcesPrebuildSteps(project) + requirements.steps
        val dispatcher = writePrebuildDispatcher(project, steps)
        // The package is complete now. A `clean` in the same command would delete it, so `clean` writes it back.
        restoreGeneratedPackageAfterClean(project)
        // The app's own files (Info.plist, Xcode project, schemes) are changed here and nowhere else, so that
        // everything added to them is written down and can be taken out again.
        syncIosHostFiles(project, configuration, product, requirements, dispatcher)
    }
}

/** Whether the tasks a build was asked for are the clean task and nothing else, under any project's path. */
internal fun onlyCleaning(taskNames: List<String>): Boolean =
    taskNames.isNotEmpty() && taskNames.all { it.substringAfterLast(':') == CLEAN_TASK_NAME }

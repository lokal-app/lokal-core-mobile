package com.lokalapps.sdk.core.buildtools

import com.lokalapps.sdk.core.buildtools.contributions.HostRequirements
import com.lokalapps.sdk.core.buildtools.prebuild.composeResourcesPrebuildSteps
import com.lokalapps.sdk.core.buildtools.prebuild.writePrebuildDispatcher
import com.lokalapps.sdk.core.buildtools.spm.GENERATED_PACKAGE_NAME
import com.lokalapps.sdk.core.buildtools.spm.configureXCFrameworkStaging
import com.lokalapps.sdk.core.buildtools.spm.kotlinXCFrameworkPrebuildStep
import com.lokalapps.sdk.core.buildtools.spm.writePackageSwift
import com.lokalapps.sdk.core.buildtools.record.CLEAN_TASK_NAME
import com.lokalapps.sdk.core.buildtools.record.CleanIosHost
import com.lokalapps.sdk.core.buildtools.record.recordDirectories
import com.lokalapps.sdk.core.buildtools.record.syncIosHostFiles

import org.gradle.api.Project

/** Coordinates the existing Payment-style generators for one host umbrella. */
internal class IosHostIntegration(
    private val project: Project,
    private val configuration: IosHostConfiguration,
    private val frameworkName: String,
) {
    fun configure(requirements: HostRequirements) {
        configureXCFrameworkStaging(project, frameworkName)
        val product = GENERATED_PACKAGE_NAME
        writePackageSwift(
            project, frameworkName, product, configuration.minimumVersion,
            requirements.packages, requirements.sources,
        )
        val steps = listOf(kotlinXCFrameworkPrebuildStep(project)) + composeResourcesPrebuildSteps(project) + requirements.steps
        val dispatcher = writePrebuildDispatcher(project, steps)
        // The app's own files (Info.plist, Xcode project, schemes) are changed here and nowhere else, so that
        // everything added to them is written down and can be taken out again.
        syncIosHostFiles(project, configuration, product, requirements, dispatcher)
        val directories = recordDirectories(project, configuration).map { it.path }
        project.tasks.register(CLEAN_TASK_NAME, CleanIosHost::class.java) { task ->
            task.group = "lokal sdk build tools"
            task.description = "Removes everything the Lokal SDK host plugin added to the app's iOS files, and its record of it."
            task.recordDirectories.set(directories)
        }
    }
}

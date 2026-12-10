package com.lokalapps.sdk.core.buildtools

import org.gradle.api.GradleException
import org.gradle.api.Project
import java.io.File

/**
 * Resolves a host-configured `.xcodeproj` bundle or its inner `project.pbxproj` to the readable
 * pbxproj file shared by project wiring, scheme discovery, and iOS app-directory resolution.
 */
@CoreHostApi
fun resolvePbxproj(project: Project, path: String): File {
    val target = project.file(path)
    val pbxproj = when {
        target.isDirectory && target.name.endsWith(XCODEPROJ_SUFFIX) ->
            File(target, PBXPROJ_FILE_NAME)

        target.isFile &&
            target.name == PBXPROJ_FILE_NAME &&
            target.parentFile?.name?.endsWith(XCODEPROJ_SUFFIX) == true -> target

        else -> null
    }
    if (pbxproj?.isFile != true) {
        throw GradleException(
            "lokalSdkHost { ios { xcodeProject = \"$path\" } } does not resolve to a " +
                ".xcodeproj (or its project.pbxproj) — looked at ${pbxproj ?: target}. Point it " +
                "at the hand-managed .xcodeproj your app uses, or remove the property to wire " +
                "the local package by hand.",
        )
    }
    return pbxproj
}

private const val XCODEPROJ_SUFFIX = ".xcodeproj"
private const val PBXPROJ_FILE_NAME = "project.pbxproj"


/** Resolves the configured project directory or Payment's conventional sibling directory. */
fun resolveIosAppDirectory(project: Project, config: IosHostConfiguration): File {
    val directory = config.xcodeProject?.let { resolvePbxproj(project, it).parentFile.parentFile } ?: project.file("../iosApp")
    if (!directory.isDirectory) throw GradleException(
        "Could not resolve the iOS app directory at $directory. Set lokalSdkHost { ios { xcodeProject = \".../App.xcodeproj\" } }.",
    )
    return directory
}

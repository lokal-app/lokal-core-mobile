package com.lokalapps.sdk.core.buildtools.spm

import com.lokalapps.sdk.core.buildtools.PrebuildStep

import org.gradle.api.Project
import java.io.File

internal const val STAGE_TASK_BASE = "lokalStageKotlinXCFramework"

internal fun kotlinXCFrameworkStageTaskPath(projectPath: String): String =
    "${projectPath.removeSuffix(":")}:$STAGE_TASK_BASE"

private const val STAGED_VARIANT = "current"

private fun xcFrameworkVariantDir(project: Project, variant: String, name: String): File =
    project.layout.buildDirectory.dir("XCFrameworks/$variant/$name.xcframework").get().asFile

fun stagedXCFrameworkDir(project: Project, name: String): File =
    xcFrameworkVariantDir(project, STAGED_VARIANT, name)

private fun stagingStampFile(project: Project): File =
    project.layout.buildDirectory.file("XCFrameworks/.lokal-staged").get().asFile

fun configureXCFrameworkStaging(project: Project, xcFrameworkName: String) {
    // Steady state. Declares the two staging tasks — nothing runs here; the pre-build step
    // (kotlinXCFrameworkPrebuildStep) invokes whichever variant matches $CONFIGURATION on every
    // Xcode build, and a developer runs one by hand for the first-ever assemble.
    registerStagingTasks(project, xcFrameworkName)

    // Bootstrap, and the reason it can't just be the task above: SwiftPM validates the
    // binaryTarget path while *resolving* the package graph, which precedes every pre-action, so
    // an empty current/ fails resolution — and the pre-action that would have populated it never
    // runs, leaving the host stuck however often it rebuilds. Only something at Gradle-sync time
    // breaks that loop, so this copies an already-assembled variant instead of assembling one (an
    // eager Kotlin/Native link on every sync is not affordable).
    seedStagedXCFrameworkIfMissing(project, xcFrameworkName)
}

private fun registerStagingTasks(project: Project, xcFrameworkName: String) {
    listOf("Debug", "Release").forEach { variant ->
        val source = xcFrameworkVariantDir(project, variant.lowercase(), xcFrameworkName)
        val staged = stagedXCFrameworkDir(project, xcFrameworkName)
        val stamp = stagingStampFile(project)
        project.tasks.register("$STAGE_TASK_BASE$variant") { task ->
            task.group = "lokal sdk build tools"
            task.description = "Assembles the $variant $xcFrameworkName XCFramework and stages " +
                "it as the binary the generated Swift package links."
            task.dependsOn("assemble$xcFrameworkName${variant}XCFramework")
            task.doLast {
                stageXCFramework(source, staged, stamp, variant.lowercase())
            }
        }
    }
}

private fun seedStagedXCFrameworkIfMissing(project: Project, xcFrameworkName: String) {
    val staged = stagedXCFrameworkDir(project, xcFrameworkName)
    if (!staged.listFiles().isNullOrEmpty()) return
    val newest = listOf("release", "debug")
        .map { it to xcFrameworkVariantDir(project, it, xcFrameworkName) }
        .filter { (_, dir) -> dir.isDirectory }
        .maxByOrNull { (_, dir) -> dir.lastModified() }
        ?: return
    stageXCFramework(newest.second, staged, stagingStampFile(project), newest.first)
}

private fun stageXCFramework(source: File, staged: File, stamp: File, variant: String) {
    check(source.isDirectory) {
        "Lokal SDK build tools: expected an assembled XCFramework at $source. Assemble it with the " +
            "$STAGE_TASK_BASE${variant.replaceFirstChar { it.uppercase() }} task."
    }
    val signature = "$variant\n" + source.walkTopDown()
        .filter { it.isFile }
        .sortedBy { it.path }
        .joinToString("\n") { "${it.relativeTo(source).path}:${it.length()}:${it.lastModified()}" }
        .hashCode()
    if (staged.isDirectory && stamp.isFile && stamp.readText() == signature) return

    staged.deleteRecursively()
    staged.parentFile.mkdirs()
    source.copyRecursively(staged, overwrite = true)
    val now = System.currentTimeMillis()
    staged.walkBottomUp().forEach { it.setLastModified(now) }
    stamp.parentFile.mkdirs()
    stamp.writeText(signature)
}

fun kotlinXCFrameworkPrebuildStep(project: Project): PrebuildStep =
    PrebuildStep(
        name = "00-kotlin-xcframework",
        script = """
            set -eu
            # Nothing to stage for a clean; Xcode runs pre-actions for that action too.
            if [ "${'$'}{ACTION:-}" = "clean" ]; then exit 0; fi

            if [ -n "${'$'}{LOKAL_SKIP_KOTLIN_ASSEMBLE:-}" ]; then
              echo "Lokal SDK build tools: LOKAL_SKIP_KOTLIN_ASSEMBLE set — leaving the staged Kotlin binary as-is"
              exit 0
            fi

            # Anything that isn't recognisably a Debug configuration gets the optimized binary:
            # an unknown configuration is far more likely to be a release/archive variant, and
            # shipping a debug Kotlin binary is the worse way to be wrong.
            case "${'$'}{CONFIGURATION:-}" in
              Debug*|debug*) variant=Debug ;;
              "") echo "warning: Lokal SDK build tools: CONFIGURATION is not set (is 'Provide build settings from' set to your app target?); staging Release." >&2
                  variant=Release ;;
              *) variant=Release ;;
            esac

            echo "Lokal SDK build tools: staging ${'$'}variant Kotlin XCFramework for configuration ${'$'}{CONFIGURATION:-<unset>}"
            cd "${project.rootDir.absolutePath}"
            ./gradlew "${kotlinXCFrameworkStageTaskPath(project.path)}${'$'}variant"
        """.trimIndent(),
    )

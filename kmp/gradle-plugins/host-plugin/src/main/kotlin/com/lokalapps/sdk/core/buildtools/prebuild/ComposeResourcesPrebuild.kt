package com.lokalapps.sdk.core.buildtools.prebuild

import com.lokalapps.sdk.core.buildtools.PrebuildStep

import org.gradle.api.Project

/** Copies the app's Compose resources into the Xcode build before it compiles, as Kotlin's own build phase did. */
internal fun composeResourcesPrebuildSteps(project: Project): List<PrebuildStep> {
    if (!project.plugins.hasPlugin("org.jetbrains.compose") ||
        project.tasks.findByName("syncComposeResourcesForIos") == null
    ) return emptyList()
    val appSetsArchs = project.providers.gradleProperty(COMPOSE_ARCHS_PROPERTY).isPresent
    return listOf(
        PrebuildStep(
            "10-compose-resources",
            composeResourcesPrebuildScript(project.rootDir.absolutePath, project.path.removeSuffix(":"), appSetsArchs),
        ),
    )
}

internal const val COMPOSE_ARCHS_PROPERTY: String = "compose.ios.resources.archs"

/**
 * Runs Compose's `syncComposeResourcesForIos`, which picks the resources by Xcode's `ARCHS`.
 *
 * A scheme pre-action runs before Xcode settles the run destination, so `ARCHS` lists every architecture the SDK
 * allows: `arm64 x86_64` for the simulator. Compose maps only `arm64` and `arm64e` and fails on anything else, so the
 * step passes Compose just those. Every iOS target has the same resources, so dropping `x86_64` loses nothing.
 * An app that sets [COMPOSE_ARCHS_PROPERTY] itself ([appSetsArchs]) keeps its own value. With no arm64 entry left,
 * Compose gets `ARCHS` unchanged and reports the problem itself.
 */
internal fun composeResourcesPrebuildScript(rootDir: String, projectPath: String, appSetsArchs: Boolean): String {
    val task = "$projectPath:syncComposeResourcesForIos"
    val run = if (appSetsArchs) {
        """./gradlew ${shellQuote(task)}"""
    } else {
        """
        archs=""
        for arch in $(printf '%s' "${'$'}{ARCHS:-}" | tr ',' ' '); do
          case "${'$'}arch" in arm64|arm64e) archs="${'$'}{archs:+${'$'}archs,}${'$'}arch" ;; esac
        done
        if [ -n "${'$'}archs" ]; then
          ./gradlew ${shellQuote(task)} "-P$COMPOSE_ARCHS_PROPERTY=${'$'}archs"
        else
          ./gradlew ${shellQuote(task)}
        fi
        """.trimIndent()
    }
    return "set -eu\n" +
        "if [ \"${'$'}{ACTION:-}\" = \"clean\" ]; then exit 0; fi\n" +
        "cd ${shellQuote(rootDir)}\n" +
        run
}

private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

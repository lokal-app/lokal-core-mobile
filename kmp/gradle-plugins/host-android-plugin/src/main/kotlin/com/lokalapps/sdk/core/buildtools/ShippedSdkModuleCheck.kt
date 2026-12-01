package com.lokalapps.sdk.core.buildtools

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult

/**
 * Stops the build when the app ships an SDK module whose Android setup Core didn't add.
 *
 * Core picks the modules to set up from declared dependencies, before anything is resolved. It misses a module
 * declared in a project that `lokalSdkProjects` leaves out, or one that comes in only through another library. The
 * app then builds, and fails when it runs that SDK's code. So once each of the app's runtime classpaths resolves,
 * every module of [group] with a contributor on it must be one of [contributed].
 */
internal fun checkShippedSdkModules(
    app: Project,
    group: String,
    known: Set<String>,
    contributed: Set<String>,
    sdkProjects: List<String>?,
) {
    if ((known - contributed).isEmpty()) return
    app.configurations
        .matching { it.isCanBeResolved && it.name.endsWith("RuntimeClasspath") && !it.name.contains("Test") }
        .configureEach { configuration ->
            configuration.incoming.afterResolve { dependencies ->
                val missed = linkedMapOf<String, MutableSet<String>>()
                dependencies.resolutionResult.allComponents.forEach { component ->
                    val id = component.id as? ModuleComponentIdentifier ?: return@forEach
                    val module = id.module.removeSuffix("-android")
                    if (id.group == group && module in known && module !in contributed) {
                        missed.getOrPut(module) { linkedSetOf() } += component.declaredBy()
                    }
                }
                if (missed.isNotEmpty()) throw GradleException(missedMessage(app, configuration.name, group, missed, sdkProjects))
            }
        }
}

/** Who asks for [this]: project paths, or the libraries it comes in through. */
private fun ResolvedComponentResult.declaredBy(): List<String> {
    val self = id as ModuleComponentIdentifier
    return dependents.mapNotNull { dependent ->
        when (val from = dependent.from.id) {
            is ProjectComponentIdentifier -> from.projectPath
            // The KMP root module points at its own Android publication: the same module, not another library.
            is ModuleComponentIdentifier ->
                if (from.group == self.group && from.module.removeSuffix("-android") == self.module.removeSuffix("-android")) null
                else "${from.group}:${from.module}"
            else -> null
        }
    }
}

private fun missedMessage(
    app: Project,
    configuration: String,
    group: String,
    missed: Map<String, Set<String>>,
    sdkProjects: List<String>?,
): String = buildString {
    append("Lokal SDKs: ${app.path} ships ")
    append(missed.keys.joinToString { "$group:$it" })
    append(" ($configuration), but Core didn't add its Android setup, so the app would fail when it runs that code.")
    missed.forEach { (module, from) -> append("\n- $module is declared by ${from.ifEmpty { listOf("an unknown source") }.joinToString()}.") }
    val projects = missed.values.flatten().filter { it.startsWith(":") }.distinct()
    val libraries = missed.values.flatten().filterNot { it.startsWith(":") }.distinct()
    if (sdkProjects != null && projects.isNotEmpty()) {
        append("\ngradle.properties sets $SDK_PROJECTS_PROPERTY=${sdkProjects.joinToString(",")}. ")
        append("Add ${projects.joinToString()} to it: Core looks for SDK modules only in the projects it lists.")
    }
    if (libraries.isNotEmpty()) {
        append("\nA module that comes in only through another library isn't found. Declare it yourself in ")
        append(if (sdkProjects != null) "one of the projects $SDK_PROJECTS_PROPERTY lists." else "${app.path} or a project it depends on.")
    }
}

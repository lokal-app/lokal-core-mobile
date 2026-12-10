package com.lokalapps.sdk.core.buildtools

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.ProjectDependency

/**
 * Finds SDK modules in declared dependencies, including project dependencies such as
 * the shared KMP module. Normalizes the Android publication suffix and stops once all
 * wanted modules are found. This is Payment SDK's existing traversal algorithm.
 *
 * Call after the Android app is evaluated. No runtime classpath is resolved, so vendor
 * plugins can still add dependencies. Referenced projects are evaluated before their
 * declarations are inspected, and visited paths prevent cycles.
 *
 * Cross-project reads are not configuration-cache compatible, as in Payment SDK.
 */
@CoreAndroidHostApi
fun Project.transitiveSdkModules(group: String, wanted: Set<String>): Set<String> =
    SdkModuleWalk(this, group, wanted) { true }.apply { visit(this@transitiveSdkModules) }.found

/**
 * [transitiveSdkModules] for a build that names the projects declaring its SDK modules, such as a React Native app's
 * `:lokal-kmp`. It reads this project's own dependencies and those of [projectPaths], and evaluates no other project.
 *
 * Walking every project dependency evaluates each one while the app is still being evaluated. A library whose build
 * script waits for the app, as `@notifee/react-native`'s does with `evaluationDependsOn(':app')`, then fails the build
 * with "Circular referencing during evaluation".
 */
@CoreAndroidHostApi
fun Project.sdkModulesInProjects(group: String, wanted: Set<String>, projectPaths: Collection<String>): Set<String> {
    val walk = SdkModuleWalk(this, group, wanted) { it in projectPaths }
    walk.visit(this)
    projectPaths.forEach { path ->
        if (findProject(path) == null) {
            throw GradleException("Lokal SDKs: the build has no project '$path', which it names as declaring SDK modules.")
        }
        walk.visit(evaluationDependsOn(path))
    }
    return walk.found
}

/** One walk from [app], which evaluates the project dependencies it [follows]. */
private class SdkModuleWalk(
    private val app: Project,
    private val group: String,
    private val wanted: Set<String>,
    private val follows: (path: String) -> Boolean,
) {
    private val visited = mutableSetOf<String>()
    val found = mutableSetOf<String>()

    fun visit(project: Project) {
        // Stop descending once every wanted module is found (empty `wanted` → true immediately,
        // so nothing is walked), or when this project has already been visited.
        if (found.containsAll(wanted) || !visited.add(project.path)) return
        project.configurations.forEach { configuration ->
            configuration.dependencies.forEach { dependency ->
                when (dependency) {
                    is ProjectDependency ->
                        if (dependency.path !in visited && follows(dependency.path)) visit(evaluate(dependency.path))
                    else -> {
                        // Plain Android hosts may declare the target publication directly
                        // (`module-android`), while contributor keys use the bare KMP name.
                        val module = dependency.name.removeSuffix("-android")
                        if (dependency.group == group && module in wanted) found += module
                    }
                }
            }
        }
    }

    /**
     * Evaluates the project at [path] from the app's evaluation. When that project's build script waits for the app,
     * Gradle's own error only says "Circular referencing during evaluation", so this one says what to do instead.
     */
    fun evaluate(path: String): Project =
        try {
            app.evaluationDependsOn(path)
        } catch (failure: Exception) {
            if (generateSequence<Throwable>(failure) { it.cause }.none { CIRCULAR_EVALUATION in it.message.orEmpty() }) throw failure
            throw GradleException(
                "Lokal SDKs: to find the SDK modules ${app.path} ships, Core's Android host plugin evaluates the projects it " +
                    "depends on, and $path waits for ${app.path} to be evaluated first. Name the projects that declare Lokal SDK " +
                    "modules in gradle.properties, for example `$SDK_PROJECTS_PROPERTY=:composeApp` (comma-separated), " +
                    "and Core searches only those. React Native apps get it from Core's config plugin at prebuild.",
                failure,
            )
        }
}

/**
 * The Gradle property that names, comma-separated, the projects declaring the app's SDK modules, such as `:lokal-kmp`.
 * Core's Android host plugin then searches only those, with [sdkModulesInProjects].
 */
@CoreAndroidHostApi
const val SDK_PROJECTS_PROPERTY = "lokalSdkProjects"

private const val CIRCULAR_EVALUATION = "Circular referencing during evaluation"

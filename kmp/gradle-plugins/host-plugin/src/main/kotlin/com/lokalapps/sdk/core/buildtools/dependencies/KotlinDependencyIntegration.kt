package com.lokalapps.sdk.core.buildtools.dependencies

import com.lokalapps.sdk.core.buildtools.CommonMainDependency
import com.lokalapps.sdk.core.buildtools.DependencyVisibility
import org.gradle.api.Project
import org.gradle.api.provider.Provider
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.mpp.Framework
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

/** Applies declared dependencies without owning any SDK's artifact selection. */
internal class KotlinDependencyIntegration(private val project: Project) {
    private fun expandCoreRuntime(dependency: CommonMainDependency): List<CommonMainDependency> {
        val parts = dependency.coordinates.split(':')
        if (parts.size != 3 || parts[0] != "com.lokalapps.sdk.core" || parts[1] != "core-runtime") return listOf(dependency)
        val manifest = java.util.Properties().apply {
            KotlinDependencyIntegration::class.java.getResourceAsStream("/lokal-core-runtime-artifacts.properties")
                .let { checkNotNull(it) { "The Core plugin's lokal-core-runtime-artifacts.properties is missing from its jar" } }
                .use { load(it) }
        }
        return manifest.getProperty("artifacts").split(',').map { artifact ->
            dependency.copy(coordinates = "${parts[0]}:$artifact:${parts[2]}")
        }
    }

    fun addToCommonMain(dependencies: Provider<List<CommonMainDependency>>) {
        project.plugins.withId("org.jetbrains.kotlin.multiplatform") {
            DependencyVisibility.values().forEach { visibility ->
                val selected = dependencies.map { requirements ->
                    requirements.flatMap { expandCoreRuntime(it) }.filter { it.visibility == visibility }
                        .map { project.dependencies.create(it.coordinates) }
                }
                project.configurations.matching { it.name == visibility.configurationName }
                    .configureEach { it.dependencies.addAllLater(selected) }
            }
        }
    }

    fun exportToAppleFrameworks(dependencies: List<CommonMainDependency>) {
        val coordinates = dependencies.flatMap { expandCoreRuntime(it) }.filter { it.exportToApple }.map { it.coordinates }.distinct()
        val kotlin = project.extensions.getByType(KotlinMultiplatformExtension::class.java)
        kotlin.targets.withType(KotlinNativeTarget::class.java).configureEach { target ->
            if (target.konanTarget.family.isAppleFamily) {
                target.binaries.withType(Framework::class.java).configureEach { framework ->
                    coordinates.forEach { framework.export(it) }
                    exportTheSelectedVersions(framework)
                }
            }
        }
    }

    /**
     * Makes [framework] export each module at the version its compile classpath selected. Gradle resolves the export
     * list, and the API list Kotlin checks it against, apart from the compile classpath, so with SDKs built on different
     * versions of a shared module (Lokal Core, say) the export list keeps the older one and the link fails.
     */
    private fun exportTheSelectedVersions(framework: Framework) {
        val compilation = framework.compilation
        val compileClasspath = project.configurations.getByName(compilation.compileDependencyConfigurationName)
        @Suppress("DEPRECATION")
        val checkedApiList = "resolvable" + compilation.apiConfigurationName.replaceFirstChar { it.uppercase() }
        project.configurations.matching { it.name == framework.exportConfigurationName || it.name == checkedApiList }
            .configureEach { it.shouldResolveConsistentlyWith(compileClasspath) }
    }
}

package com.lokalapps.sdk.core.buildtools

import com.lokalapps.sdk.core.buildtools.contributions.CORE_PERMISSIONS_CONTRIBUTOR
import com.lokalapps.sdk.core.buildtools.contributions.GENERATE_MODULES_TASK_NAME
import com.lokalapps.sdk.core.buildtools.contributions.GenerateLokalCoreModules
import com.lokalapps.sdk.core.buildtools.contributions.HostRequirements
import com.lokalapps.sdk.core.buildtools.contributions.collectHostRequirements
import com.lokalapps.sdk.core.buildtools.contributions.corePermissionContributions
import com.lokalapps.sdk.core.buildtools.dependencies.KotlinDependencyIntegration
import com.lokalapps.sdk.core.buildtools.usage.coreApiCheckMode
import com.lokalapps.sdk.core.buildtools.usage.registerCoreApiCheck

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.provider.Provider
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import java.util.ServiceLoader

/** Applies shared KMP requirements and delegates native host generation. */
class LokalSdkHostPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        checkSettingsPluginVersion(project, hostPluginVersion, HOST_PLUGIN_ID)
        // Android is checked from the compiled libraries; iOS from its Kotlin libraries, below.
        project.registerCoreApiCheck(hostPluginVersion)
        val extension = project.extensions.create("lokalSdkHost", LokalSdkHostExtension::class.java)
        // Every SDK on the settings classpath hooks in here, before the build script runs, so the
        // blocks the adapters nest into `lokalSdkHost { }` get Kotlin DSL accessors.
        ServiceLoader.load(LokalSdkHostAdapter::class.java, LokalSdkHostPlugin::class.java.classLoader)
            .forEach { it.attach(project, extension) }
        // The app's own `corePermissions(...)`: listed like an SDK's module, so it gets the same Info.plist description,
        // version and install.
        extension.register(CORE_PERMISSIONS_CONTRIBUTOR) { corePermissionContributions(extension.corePermissions) }
        // Contributors may do work (unpack sources, resolve artifacts), so once the host is evaluated and every
        // adapter has registered, the collected requirements are reused rather than collected per dependency set.
        var collected: HostRequirements? = null
        // Core's version is checked and set here, before anything resolves; see pinCoreRuntime.
        val requirements = project.provider { collected ?: collectHostRequirements(pinCoreRuntime(extension.contributions(project.hostTargets()))) }
        val dependencies = KotlinDependencyIntegration(project)
        dependencies.addToCommonMain(requirements.map { it.dependencies })
        generateCoreModuleInstaller(project, requirements)
        project.afterEvaluate {
            require(project.plugins.hasPlugin("org.jetbrains.kotlin.multiplatform")) {
                "The Lokal SDK host plugin requires Kotlin Multiplatform"
            }
            val selected = collectHostRequirements(pinCoreRuntime(extension.contributions(project.hostTargets()))).also { collected = it }
            dependencies.exportToAppleFrameworks(selected.dependencies)
            val kotlin = project.extensions.getByType(KotlinMultiplatformExtension::class.java)
            val targets = kotlin.targets.filterIsInstance<KotlinNativeTarget>()
                .filter { it.konanTarget.family.isAppleFamily }
            if (targets.isEmpty()) return@afterEvaluate
            registerIosCoreApiCheck(project, targets, hostPluginVersion, selected.optionalModules.map { it.artifact }.toSet())
            if (project.coreApiCheckMode() == "fail") targets.forEach { failOnMissingSymbols(it) }
            val frameworkName = requireNotNull(extension.ios.xcFrameworkName) {
                "Set lokalSdkHost { ios { xcFrameworkName = \"YourHostFramework\" } }"
            }
            IosHostIntegration(project, extension.ios, frameworkName).configure(selected)
        }
    }

    /**
     * Adds `LokalCoreModules.install()` to the host's commonMain: it installs the optional Core modules the selected SDKs
     * list. Kotlin/Native has no service discovery, so a module's code reaches Core only when something calls it.
     */
    private fun generateCoreModuleInstaller(project: Project, requirements: Provider<HostRequirements>) {
        val generate = project.tasks.register(GENERATE_MODULES_TASK_NAME, GenerateLokalCoreModules::class.java) { task ->
            task.group = "lokal sdk build tools"
            task.description = "Writes LokalCoreModules.install(), which installs the optional Core modules the app's SDKs list."
            task.installers.set(requirements.map { required -> required.optionalModules.map { it.installer } })
            task.outputDirectory.set(project.layout.buildDirectory.dir("generated/lokal/coreModules/kotlin"))
        }
        project.plugins.withId("org.jetbrains.kotlin.multiplatform") {
            project.extensions.getByType(KotlinMultiplatformExtension::class.java).sourceSets.matching { it.name == "commonMain" }
                .configureEach { it.kotlin.srcDir(generate.flatMap { task -> task.outputDirectory }) }
        }
    }

    /**
     * The targets declared so far. Final inside afterEvaluate; an earlier call from a dependency
     * provider sees whatever the build script has declared up to that point.
     */
    private fun Project.hostTargets(): HostTargets {
        val kotlin = extensions.findByType(KotlinMultiplatformExtension::class.java)
        val hasApple = kotlin?.targets?.any { it is KotlinNativeTarget && it.konanTarget.family.isAppleFamily } == true
        return HostTargets(hasApple = hasApple)
    }
}

/**
 * Kotlin/Native looks up everything each library uses when it links a release binary. On its own it doesn't stop
 * for what it can't find, and the app then crashes when it reaches that code; this makes it stop the link instead.
 *
 * Release binaries only. With the flag on a debug binary, an app's first debug link failed ("There are linkage errors
 * reported by the partial linkage engine") and named no library, though its release link passed with the flag; the
 * same app failed that way with the flag alone and no Core in its build. Once any debug link had succeeded without
 * the flag, it passed with it. [registerIosCoreApiCheck] is the check debug builds get.
 */
internal fun failOnMissingSymbols(target: KotlinNativeTarget) {
    target.binaries.matching { it.buildType == NativeBuildType.RELEASE }
        .configureEach { binary -> binary.freeCompilerArgs += STRICT_LINKAGE }
}

internal const val STRICT_LINKAGE = "-Xpartial-linkage-loglevel=ERROR"

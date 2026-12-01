package com.lokalapps.sdk.core.buildtools

import com.lokalapps.sdk.core.buildtools.contributions.optionalCoreModules
import com.lokalapps.sdk.core.buildtools.usage.CheckCoreApiKlibs
import com.lokalapps.sdk.core.buildtools.usage.coreApiCheckMode
import com.lokalapps.sdk.core.buildtools.usage.coreApiWorkaround
import com.lokalapps.sdk.core.buildtools.usage.describe
import org.gradle.api.Project
import org.jetbrains.kotlin.gradle.plugin.getKotlinPluginVersion
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import java.io.File

/**
 * Checks, before each of [targets] compiles, that every library built on Lokal Core finds what it uses of Core in
 * the app's Core: `lokalCheckCoreApi<Target>`. Android's check reads compiled classes; this one asks Kotlin's `klib`
 * tool what each Kotlin/Native library declares and uses. It also finds Core's optional modules that are in the app
 * though nothing [listed] them, so they have no Info.plist description.
 */
internal fun registerIosCoreApiCheck(project: Project, targets: List<KotlinNativeTarget>, coreVersion: String, listed: Set<String>) {
    val mode = project.coreApiCheckMode()
    if (mode == "off") return
    val home = kotlinNativeHome(project)
    targets.forEach { target ->
        val compilation = target.compilations.getByName("main")
        val libraries = project.configurations.getByName(compilation.compileDependencyConfigurationName)
        val check = project.tasks.register("lokalCheckCoreApi" + target.name.replaceFirstChar { it.uppercase() }, CheckCoreApiKlibs::class.java) { task ->
            task.group = "verification"
            task.description = "Checks that Lokal SDKs find the Lokal Core API they use in the app's Core (${target.name})."
            val artifacts = libraries.incoming.artifacts
            task.klibs.from(artifacts.artifactFiles)
            task.artifacts.set(artifacts.describe())
            task.root.set(libraries.incoming.resolutionResult.rootComponent)
            task.kotlinNativeHome.set(home)
            task.coreVersion.set(coreVersion)
            task.failOnMissing.set(mode == "fail")
            task.workaround.set(project.coreApiWorkaround())
            // The workaround's warning shows on every build, not once for each change of the libraries.
            task.outputs.upToDateWhen { mode != "warn" }
            task.optionalModules.set(optionalCoreModules.associate { it.artifact to it.infoPlistStrings.keys.toList() })
            task.listedOptionalModules.set(listed)
            task.report.set(project.layout.buildDirectory.file("lokal/core-api-check/${target.name}.txt"))
            // The tool comes with the Kotlin/Native distribution, which a new machine downloads first.
            task.dependsOn(project.tasks.matching { it.name == DOWNLOAD_KOTLIN_NATIVE })
        }
        compilation.compileTaskProvider.configure { it.dependsOn(check) }
    }
}

/**
 * Where the build's Kotlin/Native distribution is: `kotlin.native.home` when the build sets it, otherwise the folder
 * Kotlin downloads it to, named after the host and the Kotlin version. Apple targets only build on a Mac.
 */
internal fun kotlinNativeHome(project: Project): String {
    project.providers.gradleProperty("kotlin.native.home").orNull?.let { return it }
    val data = project.providers.gradleProperty("konan.data.dir").orNull ?: System.getenv("KONAN_DATA_DIR")
        ?: File(System.getProperty("user.home"), ".konan").path
    val architecture = if (System.getProperty("os.arch") in setOf("aarch64", "arm64")) "aarch64" else "x86_64"
    return File(data, "kotlin-native-prebuilt-macos-$architecture-${project.getKotlinPluginVersion()}").path
}

private const val DOWNLOAD_KOTLIN_NATIVE = "downloadKotlinNativeDistribution"

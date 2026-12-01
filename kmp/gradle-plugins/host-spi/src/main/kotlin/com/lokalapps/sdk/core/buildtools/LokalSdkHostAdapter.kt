package com.lokalapps.sdk.core.buildtools

import org.gradle.api.Project

/**
 * One Lokal SDK's hook into Core's host plugin (`com.lokalapps.sdk.core.host`), discovered with
 * [java.util.ServiceLoader] from `META-INF/services/com.lokalapps.sdk.core.buildtools.LokalSdkHostAdapter`
 * each time the plugin is applied to a module.
 *
 * An SDK ships its adapter in the jar the host names once in `settings.gradle.kts`. That jar sits on
 * the settings classpath, the parent of every module's build-script classpath, so the host never
 * applies an SDK-specific project plugin: it applies Core's, and the adapter does the SDK's part —
 * nests the SDK's own block into `lokalSdkHost { }` and registers its [ModuleContribution]s through
 * [LokalSdkHostExtension.register].
 *
 * The settings classpath cannot see the Kotlin Gradle plugin, so an adapter must not touch its
 * classes; what it needs to know about the module's targets arrives as [HostTargets].
 */
interface LokalSdkHostAdapter {
    fun attach(project: Project, host: LokalSdkHostExtension)
}

package com.lokalapps.sdk.core.buildtools

import org.gradle.api.Project

/**
 * One Lokal SDK's hook into Core's Android host plugin (`com.lokalapps.sdk.core.host-android`),
 * discovered with [java.util.ServiceLoader] from
 * `META-INF/services/com.lokalapps.sdk.core.buildtools.LokalSdkHostAndroidAdapter` each time the
 * plugin is applied to an application module. The Android twin of [LokalSdkHostAdapter]: the SDK's
 * jar on the settings classpath is found from every module, and the adapter registers the SDK's
 * [SdkHostAndroidContributor]s through [LokalSdkHostAndroidExtension.register].
 *
 * A contributor that applies a vendor Gradle plugin which only resolves from a repository the SDK
 * itself adds at settings time cannot carry that plugin on the settings classpath. Such an SDK puts
 * the plugin on each project's buildscript classpath from its settings contributor instead, and the
 * contributor applies it by id.
 */
interface LokalSdkHostAndroidAdapter {
    fun attach(project: Project, host: LokalSdkHostAndroidExtension)
}

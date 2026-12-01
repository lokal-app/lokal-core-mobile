package com.lokalapps.sdk.core.buildtools

import com.lokalapps.sdk.core.buildtools.hostandroid.HOST_ANDROID_PLUGIN_ID
import com.lokalapps.sdk.core.buildtools.hostandroid.checkCoreVersions
import com.lokalapps.sdk.core.buildtools.hostandroid.checkSettingsPluginVersion
import com.lokalapps.sdk.core.buildtools.hostandroid.hostAndroidPluginVersion
import com.lokalapps.sdk.core.buildtools.usage.registerCoreApiCheck
import org.gradle.api.Plugin
import org.gradle.api.Project
import java.util.ServiceLoader

/** Preserves Payment's eager Android listener and deferred dependency gate. */
class LokalSdkHostAndroidPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        checkSettingsPluginVersion(project, hostAndroidPluginVersion, HOST_ANDROID_PLUGIN_ID)
        project.registerCoreApiCheck(hostAndroidPluginVersion)
        val extension = project.extensions.create("lokalSdkHostAndroid", LokalSdkHostAndroidExtension::class.java)
        // SDKs on the settings classpath register their Android contributors here; an SDK whose
        // contributor needs a vendor plugin from its own repository registers from a project plugin instead.
        ServiceLoader.load(LokalSdkHostAndroidAdapter::class.java, LokalSdkHostAndroidPlugin::class.java.classLoader)
            .forEach { it.attach(project, extension) }
        project.plugins.withId("com.android.application") {
            project.checkCoreVersions()
            project.afterEvaluate { app ->
                extension.registrations().forEach { registration ->
                    AndroidHostContributorDispatcher(registration).contribute(app)
                }
            }
        }
    }
}

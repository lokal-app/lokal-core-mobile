package com.lokalapps.sdk.core.buildtools

import com.lokalapps.sdk.core.buildtools.usage.ANDROID_APPLICATION_PLUGIN
import com.lokalapps.sdk.core.buildtools.usage.registerCoreApiCheck
import org.gradle.api.Plugin
import org.gradle.api.initialization.Settings
import java.util.Properties

/**
 * Settings-only artifact: project plugin classes do not enter the settings classpath. The Core API check it sets up
 * needs Gradle's own API alone.
 */
class LokalSdkSettingsPlugin : Plugin<Settings> {
    override fun apply(settings: Settings) {
        // Core's host plugins check they're at this same version; the build's Gradle object is shared with every project.
        settings.gradle.extensions.extraProperties.set(SETTINGS_PLUGIN_VERSION_PROPERTY, settingsPluginVersion)
        SettingsContributorDispatcher().contribute(settings, SdkSettingsContributor::class.java.classLoader)
        // Every Android app module gets the Core API check, with or without a Core host plugin of its own: its runtime
        // classpath is the whole app, so a library only that module adds is checked too.
        settings.gradle.beforeProject { project -> project.registerCoreApiCheck(settingsPluginVersion, listOf(ANDROID_APPLICATION_PLUGIN)) }
    }
}

/** The extra property, on the build's Gradle object, that holds the version of Core's settings plugin in the build. */
internal const val SETTINGS_PLUGIN_VERSION_PROPERTY = "lokalCoreSettingsPluginVersion"

internal val settingsPluginVersion: String by lazy {
    Properties().apply {
        LokalSdkSettingsPlugin::class.java.getResourceAsStream("/lokal-core-settings.properties")
            .let { checkNotNull(it) { "The Core plugin's lokal-core-settings.properties is missing from its jar" } }
            .use { load(it) }
    }.getProperty("version") ?: error("The Core plugin's lokal-core-settings.properties has no version")
}

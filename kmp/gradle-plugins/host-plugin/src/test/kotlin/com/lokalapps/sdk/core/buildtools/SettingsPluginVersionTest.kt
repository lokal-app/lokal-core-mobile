package com.lokalapps.sdk.core.buildtools

import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SettingsPluginVersionTest {
    private fun project(settingsVersion: String?) = ProjectBuilder.builder().build().also { project ->
        settingsVersion?.let { project.gradle.extensions.extraProperties.set("lokalCoreSettingsPluginVersion", it) }
    }

    @Test fun `the same version as the settings plugin, or no settings plugin, passes`() {
        checkSettingsPluginVersion(project("0.1.0-alpha.4"), "0.1.0-alpha.4", HOST_PLUGIN_ID)
        checkSettingsPluginVersion(project(null), "0.1.0-alpha.4", HOST_PLUGIN_ID)
    }

    @Test fun `another version than the settings plugin stops the build`() {
        val failure = assertFailsWith<GradleException> { checkSettingsPluginVersion(project("0.1.0-alpha.3"), "0.1.0-alpha.4", HOST_PLUGIN_ID) }
        assertTrue(
            failure.message.orEmpty().startsWith(
                "This build applies Lokal Core's settings plugin (com.lokalapps.sdk.core.settings) at 0.1.0-alpha.3 and its " +
                    "com.lokalapps.sdk.core.host plugin at 0.1.0-alpha.4.",
            ),
            failure.message,
        )
    }
}

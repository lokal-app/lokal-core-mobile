package com.lokalapps.sdk.core.buildtools

import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import org.gradle.testfixtures.ProjectBuilder

/**
 * The names an app's build script writes: the plugin's ID and its block. They aren't in the API files, which hold
 * types, and a build script that uses them is outside this repository. A failure here isn't fixed by updating the
 * expected text: within a release line these names stay.
 */
class PublishedNamesTest {
    @Test fun thePluginIsAppliedByItsPublishedId() {
        assertNotNull(javaClass.getResource("/META-INF/gradle-plugins/com.lokalapps.sdk.core.host-android.properties"))
    }

    @Test fun theBuildScriptBlockIsLokalSdkHostAndroid() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("com.lokalapps.sdk.core.host-android")
        assertIs<LokalSdkHostAndroidExtension>(project.extensions.getByName("lokalSdkHostAndroid"))
    }
}

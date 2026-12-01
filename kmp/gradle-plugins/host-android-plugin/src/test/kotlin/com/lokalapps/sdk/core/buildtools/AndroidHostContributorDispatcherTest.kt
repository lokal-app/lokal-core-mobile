package com.lokalapps.sdk.core.buildtools

import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import kotlin.test.*

class AndroidHostContributorDispatcherTest {
    @Test fun `dispatches only shipped modules in the registered SDK group`() {
        val project = ProjectBuilder.builder().build()
        project.configurations.create("implementation")
        project.dependencies.add("implementation", "com.example.sdk:audio-android:1.0.0")
        project.dependencies.add("implementation", "com.other.sdk:unused:1.0.0")
        val calls = mutableListOf<String>()
        fun contributor(name: String) = object : SdkHostAndroidContributor {
            override val module = name
            override fun contribute(target: Project) { assertSame(project, target); calls += module }
        }
        AndroidHostContributorDispatcher(AndroidHostRegistration("com.example.sdk", listOf(
            contributor("audio"), contributor("unused"),
        ))).contribute(project)
        assertEquals(listOf("audio"), calls)
    }

    @Test fun `multiple SDKs share one Android host registration extension`() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply(LokalSdkHostAndroidPlugin::class.java)
        project.pluginManager.apply(LokalSdkHostAndroidPlugin::class.java)
        val host = project.extensions.getByType(LokalSdkHostAndroidExtension::class.java)
        host.register("com.example.alpha", emptyList())
        host.register("com.example.beta", emptyList())
        assertEquals(2, host.registrations().size)
        assertFailsWith<IllegalArgumentException> { host.register("com.example.alpha", emptyList()) }
    }
}

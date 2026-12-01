package com.lokalapps.sdk.core.buildtools

import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TransitiveDependenciesTest {

    @Test
    fun `finds bare KMP module artifact`() {
        val project = projectWithDependency(SDK_GROUP, "audio")

        assertEquals(
            setOf("audio"),
            project.transitiveSdkModules(SDK_GROUP, setOf("audio")),
        )
    }

    @Test
    fun `normalizes Android module artifact to contributor module name`() {
        val project = projectWithDependency(SDK_GROUP, "audio-android")

        assertEquals(
            setOf("audio"),
            project.transitiveSdkModules(SDK_GROUP, setOf("audio")),
        )
    }

    @Test
    fun `ignores matching artifact from another group`() {
        val project = projectWithDependency("com.example", "audio-android")

        assertTrue(project.transitiveSdkModules(SDK_GROUP, setOf("audio")).isEmpty())
    }

    @Test
    fun `does not strip Android when it is not the trailing platform suffix`() {
        val project = projectWithDependency(SDK_GROUP, "audio-android-debug")

        assertTrue(project.transitiveSdkModules(SDK_GROUP, setOf("audio")).isEmpty())
    }

    private fun projectWithDependency(group: String, artifact: String): Project {
        return ProjectBuilder.builder().build().also { project ->
            project.configurations.create("implementation")
            project.dependencies.add("implementation", "$group:$artifact:1.0.0")
        }
    }

    private companion object {
        const val SDK_GROUP = "com.example.sdk"
    }
}

package com.lokalapps.sdk.core.buildtools

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.internal.project.ProjectInternal
import org.gradle.testfixtures.ProjectBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SdkModulesInProjectsTest {

    @Test
    fun `the full walk finds modules through project dependencies`() {
        val build = reactNativeBuild()

        assertEquals(setOf("gateway"), build.app.transitiveSdkModules(SDK_GROUP, setOf("gateway")))
    }

    @Test
    fun `searches the named projects even when the app reaches them only through other projects`() {
        val build = reactNativeBuild()

        assertEquals(setOf("gateway"), build.app.sdkModulesInProjects(SDK_GROUP, setOf("gateway"), listOf(":lokal-kmp")))
    }

    @Test
    fun `reads the app's own dependencies too`() {
        val build = reactNativeBuild()
        build.app.dependencies.add("implementation", "$SDK_GROUP:upi-intent-android:1.0.0")

        assertEquals(
            setOf("gateway", "upi-intent"),
            build.app.sdkModulesInProjects(SDK_GROUP, setOf("gateway", "upi-intent"), listOf(":lokal-kmp")),
        )
    }

    @Test
    fun `does not search or evaluate projects it isn't given`() {
        val build = reactNativeBuild()
        build.notifee.dependencies.add("implementation", "$SDK_GROUP:cards:1.0.0")

        assertTrue(build.app.sdkModulesInProjects(SDK_GROUP, setOf("cards"), listOf(":lokal-kmp")).isEmpty())
        assertTrue(!build.notifee.state.executed)
    }

    @Test
    fun `a library that waits for the app no longer makes the app's walk circular`() {
        val build = reactNativeBuild()
        // What @notifee/react-native's build script does.
        build.notifee.beforeEvaluate { it.evaluationDependsOn(":app") }
        var found = emptySet<String>()
        build.app.afterEvaluate { found = it.sdkModulesInProjects(SDK_GROUP, setOf("gateway"), listOf(":lokal-kmp")) }

        (build.app as ProjectInternal).evaluate()

        assertEquals(setOf("gateway"), found)
    }

    @Test
    fun `the full walk names the library that waits for the app and the property that avoids it`() {
        val build = reactNativeBuild()
        build.notifee.beforeEvaluate { it.evaluationDependsOn(":app") }
        build.app.afterEvaluate { it.transitiveSdkModules(SDK_GROUP, setOf("gateway")) }

        val failure = assertFailsWith<Exception> { (build.app as ProjectInternal).evaluate() }
        val message = generateSequence<Throwable>(failure) { it.cause }
            .mapNotNull { it.message }.firstOrNull { it.startsWith("Lokal SDKs:") }
        checkNotNull(message) { "No Lokal SDKs message in $failure" }
        assertTrue(":notifee waits for :app" in message, message)
        assertTrue("lokalSdkProjects=:composeApp" in message, message)
    }

    @Test
    fun `other evaluation failures are not reworded`() {
        val build = reactNativeBuild()
        build.notifee.beforeEvaluate { throw IllegalStateException("notifee is broken") }

        val failure = assertFailsWith<Exception> { build.app.transitiveSdkModules(SDK_GROUP, setOf("gateway")) }
        val messages = generateSequence<Throwable>(failure) { it.cause }.mapNotNull { it.message }.toList()
        assertTrue(messages.any { "notifee is broken" in it }, messages.toString())
        assertTrue(messages.none { it.startsWith("Lokal SDKs:") }, messages.toString())
    }

    @Test
    fun `fails clearly when a named project isn't in the build`() {
        val build = reactNativeBuild()

        val failure = assertFailsWith<GradleException> {
            build.app.sdkModulesInProjects(SDK_GROUP, setOf("gateway"), listOf(":missing"))
        }
        assertTrue(":missing" in failure.message.orEmpty())
    }

    private class Build(val app: Project, val notifee: Project)

    /** :app → :bridge → :lokal-kmp → gateway, and :app → :notifee, as in a React Native app. */
    private fun reactNativeBuild(): Build {
        val root = ProjectBuilder.builder().withName("root").build()
        fun child(name: String) = ProjectBuilder.builder().withParent(root).withName(name).build()
            .also { it.configurations.create("implementation") }
        val app = child("app")
        val bridge = child("bridge")
        val kmp = child("lokal-kmp")
        val notifee = child("notifee")
        app.dependencies.add("implementation", app.dependencies.project(mapOf("path" to ":bridge")))
        app.dependencies.add("implementation", app.dependencies.project(mapOf("path" to ":notifee")))
        bridge.dependencies.add("implementation", bridge.dependencies.project(mapOf("path" to ":lokal-kmp")))
        kmp.dependencies.add("implementation", "$SDK_GROUP:gateway:1.0.0")
        return Build(app, notifee)
    }

    private companion object {
        const val SDK_GROUP = "com.example.sdk"
    }
}

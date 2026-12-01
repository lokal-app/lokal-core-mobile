package com.lokalapps.sdk.core.buildtools

import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ShippedSdkModuleCheckTest {

    @Test
    fun `fails when a project lokalSdkProjects leaves out ships an SDK module`() {
        val build = build()
        build.shared.dependencies.add("implementation", "$SDK_GROUP:gateway:1.0.0")
        checkShippedSdkModules(build.app, SDK_GROUP, setOf("gateway"), emptySet(), listOf(":composeApp"))

        val message = assertFailsWith<Exception> { build.resolve() }.lokalMessage()
        assertTrue("$SDK_GROUP:gateway" in message, message)
        assertTrue("gateway is declared by :shared" in message, message)
        assertTrue("Add :shared to it" in message, message)
    }

    @Test
    fun `passes when every shipped module was set up`() {
        val build = build()
        build.shared.dependencies.add("implementation", "$SDK_GROUP:gateway:1.0.0")
        checkShippedSdkModules(build.app, SDK_GROUP, setOf("gateway"), setOf("gateway"), listOf(":shared"))

        build.resolve()
    }

    @Test
    fun `names the library a module comes in through`() {
        val build = build()
        build.composeApp.dependencies.add("implementation", "com.example.lib:wrapper:1.0.0")
        checkShippedSdkModules(build.app, SDK_GROUP, setOf("gateway"), emptySet(), null)

        val message = assertFailsWith<Exception> { build.resolve() }.lokalMessage()
        assertTrue("gateway is declared by com.example.lib:wrapper" in message, message)
        assertTrue("Declare it yourself" in message, message)
    }

    @Test
    fun `the Android publication counts as the module`() {
        val build = build()
        build.shared.dependencies.add("implementation", "$SDK_GROUP:gateway-android:1.0.0")
        checkShippedSdkModules(build.app, SDK_GROUP, setOf("gateway"), emptySet(), listOf(":composeApp"))

        val message = assertFailsWith<Exception> { build.resolve() }.lokalMessage()
        assertTrue("gateway is declared by :shared" in message, message)
    }

    @Test
    fun `ignores SDK modules without Android setup`() {
        val build = build()
        build.shared.dependencies.add("implementation", "$SDK_GROUP:upi:1.0.0")
        checkShippedSdkModules(build.app, SDK_GROUP, setOf("gateway"), emptySet(), listOf(":composeApp"))

        build.resolve()
    }

    @Test
    fun `does not check test classpaths`() {
        val build = build()
        build.shared.dependencies.add("implementation", "$SDK_GROUP:gateway:1.0.0")
        val unitTest = build.app.configurations.create("debugUnitTestRuntimeClasspath")
            .extendsFrom(build.app.configurations.getByName("implementation"))
        checkShippedSdkModules(build.app, SDK_GROUP, setOf("gateway"), emptySet(), listOf(":composeApp"))

        unitTest.incoming.resolutionResult.allComponents
    }

    private class Build(val app: Project, val composeApp: Project, val shared: Project) {
        fun resolve() {
            app.configurations.getByName("debugRuntimeClasspath").incoming.resolutionResult.allComponents
        }
    }

    /** :app → :composeApp, :shared, as in a Compose Multiplatform app, with a Maven repository of SDK modules. */
    private fun build(): Build {
        val repository = mavenRepository()
        val root = ProjectBuilder.builder().withName("root").build()
        fun child(name: String) = ProjectBuilder.builder().withParent(root).withName(name).build().also { project ->
            val implementation = project.configurations.create("implementation")
            project.configurations.create("default").extendsFrom(implementation)
            project.repositories.maven { it.url = repository.toURI() }
        }
        val app = child("app")
        val composeApp = child("composeApp")
        val shared = child("shared")
        app.configurations.create("debugRuntimeClasspath").extendsFrom(app.configurations.getByName("implementation"))
        app.dependencies.add("implementation", app.dependencies.project(mapOf("path" to ":composeApp")))
        app.dependencies.add("implementation", app.dependencies.project(mapOf("path" to ":shared")))
        return Build(app, composeApp, shared)
    }

    private fun mavenRepository(): File = createTempDirectory("lokal-sdk-repo").toFile().also { repository ->
        fun pom(group: String, module: String, dependency: String? = null) {
            val dir = repository.resolve("${group.replace('.', '/')}/$module/1.0.0").apply { mkdirs() }
            val dependencies = dependency?.split(':')?.let { (g, m) ->
                "<dependencies><dependency><groupId>$g</groupId><artifactId>$m</artifactId><version>1.0.0</version></dependency></dependencies>"
            }.orEmpty()
            dir.resolve("$module-1.0.0.pom").writeText(
                """<project><modelVersion>4.0.0</modelVersion><groupId>$group</groupId><artifactId>$module</artifactId>""" +
                    """<version>1.0.0</version><packaging>pom</packaging>$dependencies</project>""",
            )
        }
        pom(SDK_GROUP, "gateway")
        pom(SDK_GROUP, "gateway-android")
        pom(SDK_GROUP, "upi")
        pom("com.example.lib", "wrapper", "$SDK_GROUP:gateway")
    }

    private fun Throwable.lokalMessage(): String =
        generateSequence(this) { it.cause }.mapNotNull { it.message }.firstOrNull { it.startsWith("Lokal SDKs:") }
            ?: throw AssertionError("No Lokal SDKs message in $this", this)

    private companion object {
        const val SDK_GROUP = "com.example.sdk"
    }
}

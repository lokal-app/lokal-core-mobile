package com.lokalapps.sdk.core.buildtools.hostandroid

import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CoreVersionCheckTest {
    @Test fun `an SDK library built on an older Core of the line resolves to the app's Core`() = app("0.1.0-alpha.3") { classpath ->
        classpath.resolve()
        val core = classpath.resolvedConfiguration.resolvedArtifacts.size // poms only: nothing to download
        assertEquals(0, core)
        val selected = classpath.incoming.resolutionResult.allComponents.mapNotNull { it.moduleVersion }.first { it.name == CORE_RUNTIME }
        assertEquals("0.1.0-alpha.4", selected.version)
    }

    @Test fun `an SDK library built on a newer Core stops the build when its classpath resolves`() = app("0.1.0-alpha.5") { classpath ->
        val failure = assertFailsWith<Exception> { classpath.resolve() }
        val messages = generateSequence<Throwable>(failure) { it.cause }.mapNotNull { it.message }.joinToString("\n")
        assertTrue(messages.contains("- com.example.sdk:core:1.0 is built on Lokal Core 0.1.0-alpha.5, newer than this app's Core, 0.1.0-alpha.4"), messages)
    }

    @Test fun `an SDK library built on another line stops the build`() = app("0.0.9") { classpath ->
        val failure = assertFailsWith<Exception> { classpath.resolve() }
        val messages = generateSequence<Throwable>(failure) { it.cause }.mapNotNull { it.message }.joinToString("\n")
        assertTrue(messages.contains("from the 0.0 line, and this app's Core is 0.1.0-alpha.4, from the 0.1 line"), messages)
    }

    @Test fun `another version than Core's settings plugin stops the build`() {
        val project = ProjectBuilder.builder().build()
        checkSettingsPluginVersion(project, "0.1.0-alpha.4", HOST_ANDROID_PLUGIN_ID)
        project.gradle.extensions.extraProperties.set("lokalCoreSettingsPluginVersion", "0.1.0-alpha.3")
        val failure = assertFailsWith<org.gradle.api.GradleException> { checkSettingsPluginVersion(project, "0.1.0-alpha.4", HOST_ANDROID_PLUGIN_ID) }
        assertTrue(failure.message.orEmpty().contains("settings plugin (com.lokalapps.sdk.core.settings) at 0.1.0-alpha.3 and its com.lokalapps.sdk.core.host-android plugin at 0.1.0-alpha.4"), failure.message)
    }

    /** An Android-app-shaped project on Core 0.1.0-alpha.4 with one SDK library built on [sdkCore], from a local repository. */
    private fun app(sdkCore: String, block: (org.gradle.api.artifacts.Configuration) -> Unit) {
        val root = Files.createTempDirectory("lokal-core-version-test").toFile()
        try {
            val repository = File(root, "repo")
            fun pom(group: String, name: String, version: String, dependency: String = "") =
                File(repository, "${group.replace('.', '/')}/$name/$version/$name-$version.pom").apply {
                    parentFile.mkdirs()
                    writeText(
                        """<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>""" +
                            "<groupId>$group</groupId><artifactId>$name</artifactId><version>$version</version><packaging>pom</packaging>" +
                            "<dependencies>$dependency</dependencies></project>",
                    )
                }
            listOf("0.0.9", "0.1.0-alpha.3", "0.1.0-alpha.4", "0.1.0-alpha.5").forEach { pom(CORE_GROUP, CORE_RUNTIME, it) }
            pom("com.example.sdk", "core", "1.0", "<dependency><groupId>$CORE_GROUP</groupId><artifactId>$CORE_RUNTIME</artifactId><version>$sdkCore</version></dependency>")
            val project: Project = ProjectBuilder.builder().withProjectDir(File(root, "app")).build()
            project.repositories.maven { it.url = repository.toURI() }
            val implementation = project.configurations.create("implementation") { it.isCanBeResolved = false; it.isCanBeConsumed = false }
            val classpath = project.configurations.create("debugRuntimeClasspath") { it.extendsFrom(implementation); it.isCanBeConsumed = false }
            project.checkCoreVersions("0.1.0-alpha.4")
            project.dependencies.add("implementation", "com.example.sdk:core:1.0")
            block(classpath)
        } finally {
            root.deleteRecursively()
        }
    }
}

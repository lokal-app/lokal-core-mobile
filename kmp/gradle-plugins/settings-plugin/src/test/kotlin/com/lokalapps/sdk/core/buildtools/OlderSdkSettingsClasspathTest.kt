package com.lokalapps.sdk.core.buildtools

import org.gradle.api.Plugin
import org.gradle.api.initialization.Settings
import org.gradle.testkit.runner.GradleRunner
import java.io.File
import java.nio.file.Files
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * An app with this Core and an SDK built on an older one. The SDK's settings plugin puts the Core modules it was
 * compiled against, `host-spi` and `host-android-spi`, on the settings classpath at its own, older version. Core's
 * host plugins load on a project's classpath, which asks the settings classpath first, so they got the older classes
 * and failed on what theirs had since gained (NoSuchMethodError: SourceTarget.getPackages()). Core's settings plugin
 * now asks for both modules at its own version, and Gradle takes the higher.
 *
 * The build here resolves its plugins as an app does, from Maven repositories and not from this test's classpath:
 * Core as this build publishes it (the test task publishes it to a folder first), and an SDK made here, with an
 * "older" copy of the two modules: the same jars under version 0.0.1, since only which copy is loaded is looked at.
 * The Kotlin stdlib Core's plugins ask for comes from Maven Central.
 */
class OlderSdkSettingsClasspathTest {
    private val core = File(System.getProperty("lokalPluginTestRepository") ?: error("The test task sets lokalPluginTestRepository"))

    @Test fun `Core's host plugins get their own version of the modules an older SDK brings`() {
        val directory = Files.createTempDirectory("lokal-older-sdk").toFile()
        try {
            val sdk = directory.resolve("sdk-repository").also(::writeSdkBuiltOnOlderCore)
            val repositories = "repositories { maven { url = uri(\"${core.toURI()}\") }; maven { url = uri(\"${sdk.toURI()}\") }; mavenCentral() }"
            val app = directory.resolve("app").apply { mkdirs() }
            app.resolve("settings.gradle.kts").writeText(
                """
                pluginManagement { $repositories }
                plugins {
                    id("com.lokalapps.sdk.core.settings") version "$settingsPluginVersion"
                    id("$SDK_PLUGIN_ID") version "$SDK_VERSION"
                }
                """.trimIndent(),
            )
            // Core's host plugins where an app has them, a project's classpath. They aren't applied: that needs the
            // Kotlin and Android plugins. The classes they'd be given are asked for by name instead.
            app.resolve("build.gradle.kts").writeText(
                """
                buildscript {
                    $repositories
                    dependencies {
                        classpath("$CORE_GROUP:host-plugin:$settingsPluginVersion")
                        classpath("$CORE_GROUP:host-android-plugin:$settingsPluginVersion")
                    }
                }
                val loader = buildscript.classLoader
                tasks.register("printLoaded") {
                    doLast {
                        listOf("SourceTarget", "LokalSdkHostAndroidExtension").forEach { name ->
                            val from = Class.forName("com.lokalapps.sdk.core.buildtools." + name, false, loader).protectionDomain.codeSource.location
                            println("loaded " + name + " from " + from)
                        }
                    }
                }
                """.trimIndent(),
            )
            val output = GradleRunner.create().withProjectDir(app).withArguments("printLoaded", "-q").build().output
            mapOf("SourceTarget" to "host-spi", "LokalSdkHostAndroidExtension" to "host-android-spi").forEach { (name, module) ->
                val line = output.lineSequence().firstOrNull { it.startsWith("loaded $name from ") }.orEmpty()
                assertTrue(
                    line.endsWith("$module-$settingsPluginVersion.jar"),
                    "Core's plugins must get $module $settingsPluginVersion, their own version, beside an SDK built on $OLDER_CORE. Got: $line\n$output",
                )
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    /** A Maven repository with an SDK's settings plugin, as SDKs publish one, and the older Core modules it asks for. */
    private fun writeSdkBuiltOnOlderCore(repository: File) {
        listOf("host-spi", "host-android-spi").forEach { module ->
            val published = core.resolve("${CORE_GROUP.replace('.', '/')}/$module/$settingsPluginVersion/$module-$settingsPluginVersion.jar")
            check(published.isFile) { "The test task didn't publish $module to $core" }
            published.copyTo(artifact(repository, CORE_GROUP, module, OLDER_CORE, "jar"))
            artifact(repository, CORE_GROUP, module, OLDER_CORE, "pom").writeText(pom(CORE_GROUP, module, OLDER_CORE))
        }
        val type = FixtureSdkSettingsPlugin::class.java
        JarOutputStream(artifact(repository, SDK_GROUP, SDK_ARTIFACT, SDK_VERSION, "jar").outputStream()).use { jar ->
            val file = type.name.replace('.', '/') + ".class"
            jar.putNextEntry(JarEntry(file))
            jar.write(checkNotNull(type.classLoader.getResourceAsStream(file)) { "No $file on the test classpath" }.use { it.readBytes() })
            jar.putNextEntry(JarEntry("META-INF/gradle-plugins/$SDK_PLUGIN_ID.properties"))
            jar.write("implementation-class=${type.name}\n".toByteArray())
        }
        val olderCore = listOf("host-spi", "host-android-spi").map { Triple(CORE_GROUP, it, OLDER_CORE) }
        artifact(repository, SDK_GROUP, SDK_ARTIFACT, SDK_VERSION, "pom").writeText(pom(SDK_GROUP, SDK_ARTIFACT, SDK_VERSION, dependencies = olderCore))
        // What `plugins { id(...) version ... }` asks a repository for: the plugin's marker, which points at its jar.
        val marker = "$SDK_PLUGIN_ID.gradle.plugin"
        artifact(repository, SDK_PLUGIN_ID, marker, SDK_VERSION, "pom")
            .writeText(pom(SDK_PLUGIN_ID, marker, SDK_VERSION, packaging = "pom", dependencies = listOf(Triple(SDK_GROUP, SDK_ARTIFACT, SDK_VERSION))))
    }

    private fun artifact(repository: File, group: String, name: String, version: String, extension: String): File =
        repository.resolve("${group.replace('.', '/')}/$name/$version/$name-$version.$extension").apply { parentFile.mkdirs() }

    private fun pom(group: String, name: String, version: String, packaging: String = "jar", dependencies: List<Triple<String, String, String>> = emptyList()) =
        """
        <project xmlns="http://maven.apache.org/POM/4.0.0">
          <modelVersion>4.0.0</modelVersion>
          <groupId>$group</groupId>
          <artifactId>$name</artifactId>
          <version>$version</version>
          <packaging>$packaging</packaging>
          <dependencies>
        ${dependencies.joinToString("\n") { (g, a, v) -> "    <dependency><groupId>$g</groupId><artifactId>$a</artifactId><version>$v</version><scope>compile</scope></dependency>" }}
          </dependencies>
        </project>
        """.trimIndent()

    private companion object {
        const val CORE_GROUP = "com.lokalapps.sdk.core"
        const val OLDER_CORE = "0.0.1"
        const val SDK_GROUP = "com.example.sdk"
        const val SDK_ARTIFACT = "sdk-plugin"
        const val SDK_VERSION = "1.0.0"
        const val SDK_PLUGIN_ID = "com.example.sdk.settings"
    }
}

/** The SDK's settings plugin. Naming it in an app's settings is what puts the SDK's jar, and what it asks for, there. */
class FixtureSdkSettingsPlugin : Plugin<Settings> {
    override fun apply(target: Settings) = Unit
}

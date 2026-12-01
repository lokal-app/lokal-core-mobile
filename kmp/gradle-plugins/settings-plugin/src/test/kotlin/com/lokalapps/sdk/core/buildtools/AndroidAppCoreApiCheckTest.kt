package com.lokalapps.sdk.core.buildtools

import org.gradle.testkit.runner.GradleRunner
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidAppCoreApiCheckTest {
    @Test fun `an Android app module gets the Core API check before its build, without a Core plugin of its own`() = build { directory ->
        val output = run(directory, ":app:preDebugBuild", "--dry-run")
        assertTrue(output.contains(":app:lokalCheckCoreApiDebug SKIPPED"), output)
        assertFalse(output.contains(":library:lokalCheckCoreApi"), output)
    }

    @Test fun `no module gets the check when the build turns it off`() = build { directory ->
        directory.resolve("gradle.properties").writeText("lokal.core.apiCheck=off\n")
        val output = run(directory, ":app:preDebugBuild", "--dry-run")
        assertFalse(output.contains("lokalCheckCoreApi"), output)
    }

    private fun run(directory: File, vararg arguments: String) =
        GradleRunner.create().withProjectDir(directory).withPluginClasspath().withArguments(*arguments).build().output

    /** A build with Core's settings plugin and two modules: an app shaped like an Android one, and a plain library. */
    private fun build(block: (File) -> Unit) {
        val directory = Files.createTempDirectory("lokal-settings-api-check").toFile()
        try {
            directory.resolve("settings.gradle.kts").writeText(
                """
                plugins { id("com.lokalapps.sdk.core.settings") }
                include(":app", ":library")
                """.trimIndent(),
            )
            // Stands in for the Android Gradle plugin: its id, a variant's runtime classpath and the task before its build.
            directory.resolve("buildSrc/build.gradle").apply { parentFile.mkdirs() }.writeText(
                """
                plugins { id 'java-gradle-plugin' }
                gradlePlugin { plugins { app { id = 'com.android.application'; implementationClass = 'FakeAndroidApp' } } }
                """.trimIndent(),
            )
            directory.resolve("buildSrc/src/main/java/FakeAndroidApp.java").apply { parentFile.mkdirs() }.writeText(
                """
                import org.gradle.api.Plugin;
                import org.gradle.api.Project;
                public class FakeAndroidApp implements Plugin<Project> {
                    public void apply(Project project) {
                        project.getConfigurations().create("debugRuntimeClasspath");
                        project.getTasks().register("preDebugBuild");
                    }
                }
                """.trimIndent(),
            )
            directory.resolve("app").mkdirs()
            directory.resolve("app/build.gradle.kts").writeText("""plugins { id("com.android.application") }""")
            directory.resolve("library").mkdirs()
            directory.resolve("library/build.gradle.kts").writeText("""configurations.create("debugRuntimeClasspath"); tasks.register("preDebugBuild")""")
            block(directory)
        } finally {
            directory.deleteRecursively()
        }
    }
}

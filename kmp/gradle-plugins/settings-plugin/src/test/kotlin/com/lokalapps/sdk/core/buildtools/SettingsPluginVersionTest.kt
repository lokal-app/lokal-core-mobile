package com.lokalapps.sdk.core.buildtools

import org.gradle.testkit.runner.GradleRunner
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

class SettingsPluginVersionTest {
    @Test fun `the settings plugin records its version for the host plugins`() {
        val directory = Files.createTempDirectory("lokal-settings-version").toFile()
        try {
            directory.resolve("settings.gradle.kts").writeText("""plugins { id("com.lokalapps.sdk.core.settings") }""")
            directory.resolve("build.gradle.kts").writeText(
                """tasks.register("printVersion") { val v = gradle.extensions.extraProperties["lokalCoreSettingsPluginVersion"]; doLast { println("version=" + v) } }""",
            )
            val result = GradleRunner.create().withProjectDir(directory).withPluginClasspath().withArguments("printVersion", "-q").build()
            assertTrue(result.output.contains("version=$settingsPluginVersion"), result.output)
        } finally {
            directory.deleteRecursively()
        }
    }
}

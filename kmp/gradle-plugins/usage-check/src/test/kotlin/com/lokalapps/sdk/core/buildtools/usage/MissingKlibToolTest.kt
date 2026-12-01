package com.lokalapps.sdk.core.buildtools.usage

import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MissingKlibToolTest {
    @Test fun `a Kotlin distribution without the klib tool stops the build, naming where it looked and the ways out`() {
        val failure = assertFailsWith<GradleException> { task(failOnMissing = true).check() }
        val message = failure.message.orEmpty()
        assertTrue(message.contains("Kotlin's klib tool isn't at ${File("/nowhere/kotlin-native/konan/lib/kotlin-native-compiler-embeddable.jar")}"), message)
        assertTrue(message.contains("Set kotlin.native.home") && message.contains("lokal.core.apiCheck=warn"), message)
    }

    @Test fun `with warn it goes on, and the report says the check didn't run`() {
        val task = task(failOnMissing = false)
        task.check()
        assertTrue(task.report.get().asFile.readText().startsWith("Lokal Core's API check for iOS can't run"))
    }

    private fun task(failOnMissing: Boolean): CheckCoreApiKlibs {
        val project = ProjectBuilder.builder().build()
        // Gradle makes an output file's folder before a task runs; calling the action directly doesn't.
        project.layout.buildDirectory.get().asFile.mkdirs()
        val libraries = project.configurations.create("iosArm64CompileKlibraries")
        return project.tasks.register("lokalCheckCoreApiIosArm64", CheckCoreApiKlibs::class.java) { task ->
            task.root.set(libraries.incoming.resolutionResult.rootComponent)
            task.artifacts.set(emptyList())
            task.kotlinNativeHome.set("/nowhere/kotlin-native")
            task.coreVersion.set("0.1.0-alpha.4")
            task.failOnMissing.set(failOnMissing)
            task.optionalModules.set(emptyMap())
            task.listedOptionalModules.set(emptySet())
            task.report.set(project.layout.buildDirectory.file("report.txt"))
        }.get()
    }
}

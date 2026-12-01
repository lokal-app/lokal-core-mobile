package com.lokalapps.sdk.core.buildtools.prebuild

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ComposeResourcesPrebuildTest {
    private val root: File = Files.createTempDirectory("compose-prebuild").toFile()
    private val calls = File(root, "gradlew-calls.txt")

    init {
        File(root, "gradlew").apply {
            writeText("#!/bin/sh\necho \"$*\" >> '${calls.absolutePath}'\n")
            setExecutable(true)
        }
    }

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    private fun run(appSetsArchs: Boolean = false, vararg env: Pair<String, String>): String {
        val script = File(root, "step.sh").apply {
            writeText(composeResourcesPrebuildScript(root.absolutePath, ":composeApp", appSetsArchs))
        }
        val process = ProcessBuilder("sh", script.absolutePath).redirectErrorStream(true).apply {
            environment().remove("ARCHS")
            environment().remove("ACTION")
            environment().putAll(env)
        }.start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), output)
        return if (calls.exists()) calls.readText().trim() else ""
    }

    @Test
    fun `a simulator pre-action passes Compose only the arm64 entries of ARCHS`() {
        assertEquals(
            ":composeApp:syncComposeResourcesForIos -P$COMPOSE_ARCHS_PROPERTY=arm64",
            run(env = arrayOf("ARCHS" to "arm64 x86_64")),
        )
    }

    @Test
    fun `comma-separated ARCHS and arm64e are kept`() {
        assertEquals(
            ":composeApp:syncComposeResourcesForIos -P$COMPOSE_ARCHS_PROPERTY=arm64,arm64e",
            run(env = arrayOf("ARCHS" to "x86_64,arm64,arm64e")),
        )
    }

    @Test
    fun `with no arm64 entry Compose gets ARCHS unchanged`() {
        assertEquals(":composeApp:syncComposeResourcesForIos", run(env = arrayOf("ARCHS" to "x86_64")))
        calls.delete()
        assertEquals(":composeApp:syncComposeResourcesForIos", run())
    }

    @Test
    fun `an app that sets the property itself keeps its value`() {
        assertEquals(
            ":composeApp:syncComposeResourcesForIos",
            run(appSetsArchs = true, "ARCHS" to "arm64 x86_64"),
        )
    }

    @Test
    fun `a clean runs nothing`() {
        assertEquals("", run(env = arrayOf("ARCHS" to "arm64", "ACTION" to "clean")))
    }
}

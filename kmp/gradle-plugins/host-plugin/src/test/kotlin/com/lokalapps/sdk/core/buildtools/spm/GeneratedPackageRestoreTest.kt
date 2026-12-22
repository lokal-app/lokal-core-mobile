package com.lokalapps.sdk.core.buildtools.spm

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeneratedPackageRestoreTest {
    private fun packageDir(): File = Files.createTempDirectory("generated-package").toFile().also { directory ->
        File(directory, "Package.swift").writeText("// made-up package")
        File(directory, "Sources/Umbrella/Umbrella.swift").apply { parentFile.mkdirs(); writeText("// made-up source") }
        File(directory, "lokal-prebuild.sh").apply { writeText("#!/bin/sh"); setExecutable(true) }
    }

    @Test
    fun `a deleted package is written back as it was`() {
        val directory = packageDir()
        val files = generatedFilesIn(directory)
        assertEquals(listOf("Package.swift", "Sources/Umbrella/Umbrella.swift", "lokal-prebuild.sh"), files.map { it.path })

        directory.deleteRecursively()
        restoreGeneratedFiles(directory, files)

        assertEquals("// made-up package", File(directory, "Package.swift").readText())
        assertEquals("// made-up source", File(directory, "Sources/Umbrella/Umbrella.swift").readText())
        assertTrue(File(directory, "lokal-prebuild.sh").canExecute())
        directory.deleteRecursively()
    }

    @Test
    fun `a file that is still there and the same is not written again`() {
        val directory = packageDir()
        val files = generatedFilesIn(directory)
        val file = File(directory, "Package.swift")
        file.setLastModified(1_000_000)

        restoreGeneratedFiles(directory, files)

        assertEquals(1_000_000, file.lastModified())
        assertContentEquals("// made-up package".toByteArray(), file.readBytes())
        directory.deleteRecursively()
    }

    @Test
    fun `a missing folder has no files`() {
        assertEquals(emptyList(), generatedFilesIn(File("made-up-folder-that-is-not-there")).map { it.path })
    }
}

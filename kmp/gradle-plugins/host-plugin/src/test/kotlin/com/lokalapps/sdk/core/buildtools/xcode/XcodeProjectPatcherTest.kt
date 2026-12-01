package com.lokalapps.sdk.core.buildtools.xcode

import org.gradle.api.GradleException
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class XcodeProjectPatcherTest {

    @Test
    fun `recognises quoted and unquoted spellings of the same local package path`() {
        val quoted = """relativePath = "../.lokal-sdk-host/build/lokal/LokalSdkUmbrella";"""
        val unquoted = """relativePath = ../.lokal-sdk-host/build/lokal/LokalSdkUmbrella;"""

        assertTrue(hasLocalPackageReference(quoted, "../.lokal-sdk-host/build/lokal/LokalSdkUmbrella"))
        assertTrue(hasLocalPackageReference(unquoted, "../.lokal-sdk-host/build/lokal/LokalSdkUmbrella"))
    }

    @Test
    fun `normalizes local package path segments before comparing`() {
        val project = """relativePath = ../build/../build/lokal/LokalSdkUmbrella;"""

        assertTrue(hasLocalPackageReference(project, "../build/lokal/LokalSdkUmbrella"))
    }

    @Test
    fun `upgrades pre-Xcode-15 object versions for local packages`() {
        listOf(54, 55).forEach { oldVersion ->
            assertEquals(
                "archiveVersion = 1;\nobjectVersion = 56;\nrootObject = ABC;",
                ensureLocalPackageObjectVersion(
                    File("Host.xcodeproj/project.pbxproj"),
                    "archiveVersion = 1;\nobjectVersion = $oldVersion;\nrootObject = ABC;",
                ),
            )
        }
    }

    @Test
    fun `keeps supported and newer object versions unchanged`() {
        listOf(56, 60, 77).forEach { version ->
            val text = "objectVersion = $version;"

            assertEquals(
                text,
                ensureLocalPackageObjectVersion(File("project.pbxproj"), text),
            )
        }
    }

    @Test
    fun `rejects project text without a numeric object version`() {
        val error = assertFailsWith<GradleException> {
            ensureLocalPackageObjectVersion(
                File("Host.xcodeproj/project.pbxproj"),
                "objectVersion = unknown;",
            )
        }

        assertTrue(error.message.orEmpty().contains("no numeric objectVersion"))
    }
}

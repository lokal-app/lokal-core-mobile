package com.lokalapps.sdk.core.buildtools.contributions

import com.lokalapps.sdk.core.buildtools.HostContribution
import com.lokalapps.sdk.core.buildtools.InfoPlistEntries
import com.lokalapps.sdk.core.buildtools.ModuleContribution
import com.lokalapps.sdk.core.buildtools.SourceTarget
import com.lokalapps.sdk.core.buildtools.VendorPackage
import com.lokalapps.sdk.core.buildtools.spm.writePackageSwift
import com.lokalapps.sdk.core.buildtools.xcode.mergeInfoPlist

import org.gradle.testfixtures.ProjectBuilder
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class HostContributionCollectorTest {
    private fun module(id: String, vararg contributions: HostContribution) =
        ModuleContribution(id, contributions.toList())

    @Test fun `duplicate module identities are rejected`() {
        assertFailsWith<IllegalArgumentException> {
            collectHostRequirements(listOf(module("alpha/core"), module("alpha/core")))
        }
    }

    @Test fun `removed Swift targets and their empty folders are cleaned`() = withProject { project ->
        val input = File(project.projectDir, "input").apply { mkdirs() }
        File(input, "Bridge.swift").writeText("public class Bridge {}")
        writePackageSwift(project, "Host", "HostSdkUmbrella", "16.0", emptyList(), listOf(SourceTarget("Bridge", input.path)))
        val sources = File(project.layout.buildDirectory.get().asFile, "lokal/LokalSdkUmbrella/Sources")
        assertTrue(File(sources, "Bridge/Bridge.swift").isFile)
        writePackageSwift(project, "Host", "HostSdkUmbrella", "16.0", emptyList(), emptyList())
        assertFalse(File(sources, "Bridge").exists())
        assertTrue(File(sources, "HostSdkUmbrella/Umbrella.swift").isFile)
    }

    private val vendor = VendorPackage("https://example.com/vendor.git", "1.0.0", "vendor", "VendorProduct")

    @Test fun `a source target lists the vendor products it names and no others`() = withProject { project ->
        val input = File(project.projectDir, "input").apply { mkdirs() }
        File(input, "Bridge.swift").writeText("import VendorProduct")
        val other = vendor.copy(url = "https://example.com/other.git", packageName = "other", productName = "OtherProduct")
        writePackageSwift(
            project, "Host", "HostSdkUmbrella", "16.0", listOf(vendor, other),
            listOf(SourceTarget("Bridge", input.path, packages = listOf("vendor")), SourceTarget("Plain", input.path)),
        )
        val written = File(project.layout.buildDirectory.get().asFile, "lokal/LokalSdkUmbrella/Package.swift").readText()
        val bridge = written.substringAfter("name: \"Bridge\",").substringBefore("path: \"Sources/Bridge\"")
        assertTrue(".product(name: \"VendorProduct\", package: \"vendor\")" in bridge, written)
        assertFalse("OtherProduct" in bridge, written)
        // A target that names no package is written as before.
        assertEquals("", written.substringAfter("name: \"Plain\",").substringBefore("path: \"Sources/Plain\"").trim())
    }

    @Test fun `a source target naming a package nobody contributes fails by name`() = withProject { project ->
        val input = File(project.projectDir, "input").apply { mkdirs() }
        File(input, "Bridge.swift").writeText("import VendorProduct")
        val failure = assertFailsWith<IllegalArgumentException> {
            writePackageSwift(project, "Host", "HostSdkUmbrella", "16.0", emptyList(), listOf(SourceTarget("Bridge", input.path, packages = listOf("vendor"))))
        }
        assertTrue("'Bridge'" in failure.message.orEmpty() && "'vendor'" in failure.message.orEmpty(), failure.message)
    }

    @Test fun `one source target can't be contributed with different vendor packages`() = withProject { project ->
        val input = File(project.projectDir, "input").apply { mkdirs() }
        File(input, "Bridge.swift").writeText("import VendorProduct")
        assertFailsWith<IllegalArgumentException> {
            writePackageSwift(project, "Host", "HostSdkUmbrella", "16.0", listOf(vendor),
                listOf(SourceTarget("Bridge", input.path, packages = listOf("vendor")), SourceTarget("Bridge", input.path)))
        }
    }

    @Test fun `plist query schemes preserve host values and repeated sync is unchanged`() = withProject { project ->
        val plist = File(project.projectDir, "Info.plist").apply { writeText("<plist version=\"1.0\"><dict><key>LSApplicationQueriesSchemes</key><array><string>host</string></array></dict></plist>") }
        mergeInfoPlist(plist, InfoPlistEntries(listOf("host", "added")))
        val result = plist.readText()
        mergeInfoPlist(plist, InfoPlistEntries(listOf("host", "added")))
        assertEquals(result, plist.readText()); assertTrue(result.contains("<string>host</string>"))
    }

    @Test fun `plist arrays from several modules are merged without duplicates`() {
        val requirements = collectHostRequirements(listOf(
            module("alpha/core", InfoPlistEntries(arrays = mapOf("UIBackgroundModes" to listOf("audio")))),
            module("beta/core", InfoPlistEntries(arrays = mapOf("UIBackgroundModes" to listOf("audio", "fetch")))),
        ))
        assertEquals(mapOf("UIBackgroundModes" to listOf("audio", "fetch")), requirements.infoPlist.arrays)
    }

    @Test fun `query schemes are shorthand for their plist array`() {
        val requirements = collectHostRequirements(listOf(module("alpha/core", InfoPlistEntries(listOf("upi")))))
        assertEquals(mapOf("LSApplicationQueriesSchemes" to listOf("upi")), requirements.infoPlist.arrays)
    }

    @Test fun `modules may repeat a plist string but not disagree on it`() {
        val same = collectHostRequirements(listOf(
            module("alpha/core", InfoPlistEntries(strings = mapOf("Key" to "value"))),
            module("beta/core", InfoPlistEntries(strings = mapOf("Key" to "value"))),
        ))
        assertEquals(mapOf("Key" to "value"), same.infoPlist.strings)
        val error = assertFailsWith<IllegalArgumentException> {
            collectHostRequirements(listOf(
                module("alpha/core", InfoPlistEntries(strings = mapOf("Key" to "one"))),
                module("beta/core", InfoPlistEntries(strings = mapOf("Key" to "two"))),
            ))
        }
        assertTrue(error.message.orEmpty().let { it.contains("alpha/core") && it.contains("beta/core") })
    }

    @Test fun `a plist key cannot be both an array and a string`() {
        assertFailsWith<IllegalArgumentException> {
            collectHostRequirements(listOf(
                module("alpha/core", InfoPlistEntries(arrays = mapOf("Key" to listOf("a")))),
                module("beta/core", InfoPlistEntries(strings = mapOf("Key" to "b"))),
            ))
        }
    }

    private fun withProject(block: (org.gradle.api.Project) -> Unit) {
        val directory = Files.createTempDirectory("lokal-host-test").toFile()
        try { block(ProjectBuilder.builder().withProjectDir(directory).build()) }
        finally { directory.deleteRecursively() }
    }
}

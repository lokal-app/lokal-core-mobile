package com.lokalapps.sdk.core.buildtools.xcode

import com.lokalapps.sdk.core.buildtools.HostIntegrationTest
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assume.assumeTrue
import java.util.concurrent.TimeUnit
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class XcodeResourceMembershipTest {
    @Test fun existingNavigatorReferenceGetsApplicationMembership() = fixture { root, projectFile ->
        addReference(projectFile, "Config.json")
        val text = sync(root, projectFile, "Config.json")
        assertEquals(1, fileReferenceCount(text))
        assertApplicationResource(text, FILE_ID)
    }

    @Test fun membershipInAnotherTargetIsPreservedAndDoesNotReplaceApplicationMembership() = fixture { root, projectFile ->
        addReference(projectFile, "Config.json")
        projectFile.appendSection("PBXBuildFile", "\t\t$TEST_BUILD_ID /* Config.json in Resources */ = {isa = PBXBuildFile; fileRef = $FILE_ID /* Config.json */; };\n")
        projectFile.appendSection("PBXResourcesBuildPhase", "\t\t$TEST_PHASE_ID /* Resources */ = {\n\t\t\tisa = PBXResourcesBuildPhase;\n\t\t\tfiles = (\n\t\t\t\t$TEST_BUILD_ID /* Config.json in Resources */,\n\t\t\t);\n\t\t};\n")
        val text = sync(root, projectFile, "Config.json")
        assertApplicationResource(text, FILE_ID)
        assertTrue(phase(text, TEST_PHASE_ID).contains(TEST_BUILD_ID))
        assertEquals(2, Regex("isa = PBXBuildFile; fileRef = $FILE_ID").findAll(text).count())
    }

    @Test fun correctApplicationMembershipIsReused() = fixture { root, projectFile ->
        addReference(projectFile, "Config.json")
        projectFile.appendSection("PBXBuildFile", "\t\t$TEST_BUILD_ID /* Config.json in Resources */ = {isa = PBXBuildFile; fileRef = $FILE_ID /* Config.json */; };\n")
        projectFile.writeText(projectFile.readText().replace("\t\t\tisa = PBXResourcesBuildPhase;\n\t\t\tfiles = (", "\t\t\tisa = PBXResourcesBuildPhase;\n\t\t\tfiles = (\n\t\t\t\t$TEST_BUILD_ID /* Config.json in Resources */,"))
        val text = sync(root, projectFile, "Config.json")
        assertApplicationResource(text, FILE_ID)
        assertEquals(1, Regex("isa = PBXBuildFile; fileRef = $FILE_ID").findAll(text).count())
    }

    @Test fun quotedGroupRelativeReferenceIsReused() = fixture { root, projectFile ->
        addReference(projectFile, "Config.json", groupPath = "Fixtures Folder")
        val text = sync(root, projectFile, "Fixtures Folder/Config.json")
        assertEquals(1, fileReferenceCount(text))
        assertApplicationResource(text, FILE_ID)
    }

    @Test fun sameFilenameInAnotherGroupDoesNotCaptureTheRequestedResource() = fixture { root, projectFile ->
        addReference(projectFile, "Config.json", groupPath = "Other")
        val text = sync(root, projectFile, "Config.json")
        assertEquals(2, fileReferenceCount(text))
        val app = phase(text, APP_PHASE_ID)
        val oldBuild = Regex("([A-F0-9]{24}) /\\* [^\\n]* \\*/ = \\{isa = PBXBuildFile; fileRef = $FILE_ID").find(text)
        assertTrue(oldBuild == null || !app.contains(oldBuild.groupValues[1]))
        assertEquals(1, resourceBuildIds(text).count { app.contains(it) })
    }

    @Test fun sourceRootReferenceDoesNotDependOnItsNavigatorGroup() = fixture { root, projectFile ->
        addReference(projectFile, "Fixtures Folder/../Config.json", groupPath = "Other", sourceTree = "SOURCE_ROOT")
        val text = sync(root, projectFile, "Config.json")
        assertEquals(1, fileReferenceCount(text))
        assertApplicationResource(text, FILE_ID)
    }

    @Test fun ambiguousResourceReferencesFailClearly() = fixture { root, projectFile ->
        addReference(projectFile, "Config.json")
        val duplicate = "555555555555555555555555"
        projectFile.appendSection("PBXFileReference", "\t\t$duplicate /* Config.json */ = {isa = PBXFileReference; path = Config.json; sourceTree = SOURCE_ROOT; };\n")
        val failure = kotlin.test.assertFailsWith<org.gradle.api.GradleException> { sync(root, projectFile, "Config.json") }
        assertTrue(failure.message.orEmpty().contains("ambiguous file references"))
    }

    @Test fun unsupportedResourceSourceTreeFailsRatherThanSelectingAnUnrelatedFile() = fixture { root, projectFile ->
        addReference(projectFile, "Config.json", sourceTree = "SDKROOT")
        val failure = kotlin.test.assertFailsWith<org.gradle.api.GradleException> { sync(root, projectFile, "Config.json") }
        assertTrue(failure.message.orEmpty().contains("unsupported sourceTree 'SDKROOT'"))
    }

    @Test fun realXcodeBuildIncludesAPreviouslyUnbundledResource() {
        assumeTrue("Opt in with LOKAL_XCODE_RESOURCE_FIXTURE=1 when Xcode and XcodeGen are installed",
            System.getenv("LOKAL_XCODE_RESOURCE_FIXTURE") == "1")
        val root = Files.createTempDirectory("lokal-xcode-resource-bundle").toFile()
        try {
            File(root, "Sources/App.swift").apply {
                parentFile.mkdirs()
                writeText("import UIKit\n@main final class AppDelegate: UIResponder, UIApplicationDelegate {}\n")
            }
            val resource = File(root, "Resources/Config.json").apply {
                parentFile.mkdirs(); writeText("{\"fixture\":\"bundled\"}\n")
            }
            File(root, "ResourceAnchor.txt").writeText("existing resource phase")
            File(root, "project.yml").writeText("""
                name: ResourceFixture
                options:
                  deploymentTarget:
                    iOS: "16.0"
                settings:
                  base:
                    PRODUCT_BUNDLE_IDENTIFIER: com.lokalapps.core.resourcefixture
                    GENERATE_INFOPLIST_FILE: YES
                    CODE_SIGNING_ALLOWED: NO
                    SWIFT_VERSION: "5.0"
                targets:
                  ResourceFixture:
                    type: application
                    platform: iOS
                    dependencies:
                      - sdk: UIKit.framework
                    sources:
                      - path: Sources
                      - path: ResourceAnchor.txt
                      - path: Resources/Config.json
                        buildPhase: none
            """.trimIndent())
            command(root, "xcodegen", "generate", "--spec", "project.yml")
            val project = ProjectBuilder.builder().withProjectDir(root).build()
            val packageDir = project.layout.buildDirectory.dir("lokal/LokalSdkUmbrella").get().asFile
            File(packageDir, "Sources/HostUmbrella/Host.swift").apply {
                parentFile.mkdirs(); writeText("public enum HostUmbrella {}\n")
            }
            File(packageDir, "Package.swift").writeText("""
                // swift-tools-version:5.9
                import PackageDescription
                let package = Package(name: "HostUmbrella", platforms: [.iOS("16.0")],
                    products: [.library(name: "HostUmbrella", targets: ["HostUmbrella"])],
                    targets: [.target(name: "HostUmbrella")])
            """.trimIndent())
            val bundle = File(root, "ResourceFixture.xcodeproj")
            val pbxproj = File(bundle, "project.pbxproj")
            assertTrue(!pbxproj.readText().contains("Config.json in Resources"))
            patchXcodeProjectIfConfigured(project, bundle.path, "HostUmbrella", listOf(resource.path))
            val patched = pbxproj.readText()
            patchXcodeProjectIfConfigured(project, bundle.path, "HostUmbrella", listOf(resource.path))
            assertEquals(patched, pbxproj.readText())
            command(root, "xcodebuild", "-project", bundle.path, "-scheme", "ResourceFixture",
                "-configuration", "Release", "-sdk", "iphonesimulator", "-destination", "generic/platform=iOS Simulator",
                "-derivedDataPath", File(root, "DerivedData").path, "CODE_SIGNING_ALLOWED=NO", "build")
            val copied = File(root, "DerivedData/Build/Products/Release-iphonesimulator/ResourceFixture.app/Config.json")
            assertEquals(resource.readText(), copied.readText())
            println("Verified Release simulator app bundle contains the previously unbundled Config.json")
        } finally { root.deleteRecursively() }
    }

    private fun command(root: File, vararg arguments: String) {
        val log = File(root, "${arguments[0]}.log")
        val process = ProcessBuilder(*arguments).directory(root).redirectErrorStream(true).redirectOutput(log).start()
        val completed = process.waitFor(120, TimeUnit.SECONDS)
        if (!completed) process.destroyForcibly()
        assertTrue(completed, "${arguments[0]} timed out; ${log.readText()}")
        assertEquals(0, process.exitValue(), log.readText())
    }

    private fun sync(root: File, projectFile: File, resourcePath: String): String {
        val resource = File(root, "ios/$resourcePath").apply { parentFile.mkdirs(); writeText("fixture resource") }
        val project = ProjectBuilder.builder().withProjectDir(root).build()
        fun run() = patchXcodeProjectIfConfigured(project, projectFile.parentFile.path, "HostUmbrella", listOf(resource.path))
        run()
        val first = projectFile.readText()
        run()
        assertEquals(first, projectFile.readText(), "Second sync must be byte-identical")
        return first
    }

    private fun addReference(project: File, path: String, groupPath: String? = null, sourceTree: String = "<group>") {
        project.appendSection("PBXFileReference", "\t\t$FILE_ID /* Config.json */ = {isa = PBXFileReference; lastKnownFileType = text.json; path = \"$path\"; sourceTree = \"$sourceTree\"; };\n")
        if (groupPath == null) {
            project.writeText(project.readText().replace("children = (", "children = (\n\t\t\t\t$FILE_ID /* Config.json */,"))
        } else {
            project.writeText(project.readText().replace("children = (", "children = (\n\t\t\t\t$GROUP_ID /* Fixture group */,"))
            project.appendSection("PBXGroup", "\t\t$GROUP_ID /* Fixture group */ = {\n\t\t\tisa = PBXGroup;\n\t\t\tchildren = (\n\t\t\t\t$FILE_ID /* Config.json */,\n\t\t\t);\n\t\t\tpath = \"$groupPath\";\n\t\t\tsourceTree = \"<group>\";\n\t\t};\n")
        }
    }

    private fun assertApplicationResource(text: String, reference: String) {
        val builds = Regex("([A-F0-9]{24}) /\\* [^\\n]* \\*/ = \\{isa = PBXBuildFile; fileRef = $reference").findAll(text).map { it.groupValues[1] }.toList()
        assertEquals(1, builds.count { phase(text, APP_PHASE_ID).contains(it) }, "Resource must have exactly one application Resources membership")
    }

    private fun resourceBuildIds(text: String): List<String> =
        Regex("([A-F0-9]{24}) /\\* [^\\n]* \\*/ = \\{isa = PBXBuildFile; fileRef = ").findAll(text).map { it.groupValues[1] }.toList()

    private fun phase(text: String, id: String): String =
        assertNotNull(Regex("$id /\\* Resources \\*/ = \\{.*?\\n\\t\\t\\};", RegexOption.DOT_MATCHES_ALL).find(text), "Resources phase $id").value

    private fun fileReferenceCount(text: String) = Regex("isa = PBXFileReference;").findAll(text).count()

    private fun File.appendSection(name: String, entry: String) {
        val text = readText()
        val end = "/* End $name section */"
        writeText(if (text.contains(end)) text.replace(end, entry + end)
            else text.replace("\t};\n\trootObject = ", "/* Begin $name section */\n$entry$end\n\t};\n\trootObject = "))
    }

    private fun fixture(block: (File, File) -> Unit) {
        val root = Files.createTempDirectory("lokal-resource-membership").toFile()
        try {
            val project = File(root, "ios/Host.xcodeproj/project.pbxproj").apply { parentFile.mkdirs(); writeText(HostIntegrationTest.PROJECT) }
            block(root, project)
        } finally { root.deleteRecursively() }
    }

    private companion object {
        const val FILE_ID = "111111111111111111111111"
        const val GROUP_ID = "222222222222222222222222"
        const val TEST_BUILD_ID = "333333333333333333333333"
        const val TEST_PHASE_ID = "444444444444444444444444"
        const val APP_PHASE_ID = "CCCCCCCCCCCCCCCCCCCCCCCC"
    }
}

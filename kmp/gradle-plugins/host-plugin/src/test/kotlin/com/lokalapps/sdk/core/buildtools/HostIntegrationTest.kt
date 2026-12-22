package com.lokalapps.sdk.core.buildtools

import com.lokalapps.sdk.core.buildtools.prebuild.writePrebuildDispatcher
import com.lokalapps.sdk.core.buildtools.spm.GENERATED_PACKAGE_NAME
import com.lokalapps.sdk.core.buildtools.spm.configureXCFrameworkStaging
import com.lokalapps.sdk.core.buildtools.spm.stagedXCFrameworkDir
import com.lokalapps.sdk.core.buildtools.spm.writePackageSwift
import com.lokalapps.sdk.core.buildtools.xcode.patchXcodeProjectIfConfigured
import com.lokalapps.sdk.core.buildtools.xcode.patchXcodeSchemesIfConfigured

import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class HostIntegrationTest {
    @Test
    fun `staging switches debug release debug and leaves an unchanged variant alone`() = withProject { project ->
        val debug = framework(project, "debug", "debug binary")
        framework(project, "release", "release binary")
        configureXCFrameworkStaging(project, "Host")
        fun stage(variant: String) {
            val task = project.tasks.getByName("lokalStageKotlinXCFramework$variant")
            task.actions.forEach { it.execute(task) }
        }
        val staged = File(stagedXCFrameworkDir(project, "Host"), "Host.framework/Host")
        stage("Debug")
        assertEquals("debug binary", staged.readText())
        assertTrue(staged.lastModified() > debug.lastModified())
        stage("Release")
        assertEquals("release binary", staged.readText())
        stage("Debug")
        assertEquals("debug binary", staged.readText())
        val timestamp = staged.lastModified()
        stage("Debug")
        assertEquals(timestamp, staged.lastModified())
    }

    @Test
    fun `xcode package resource and scheme wiring remains byte identical on second sync`() = withProject { project ->
        val bundle = File(project.projectDir, "ios/Host.xcodeproj")
        val pbxproj = File(bundle, "project.pbxproj").apply {
            parentFile.mkdirs()
            writeText(PROJECT)
        }
        val scheme = File(bundle, "xcshareddata/xcschemes/Host.xcscheme").apply {
            parentFile.mkdirs()
            writeText(SCHEME)
        }
        val resource = File(project.projectDir, "ios/Config.json").apply { writeText("{}") }
        val dispatcher = assertNotNull(writePrebuildDispatcher(project, listOf(PrebuildStep("00-prepare", "true"))))
        fun sync() {
            patchXcodeProjectIfConfigured(project, bundle.path, "HostUmbrella", listOf(resource.relativeTo(project.projectDir).path))
            patchXcodeSchemesIfConfigured(project, bundle.path, null, dispatcher)
        }
        sync()
        val projectText = pbxproj.readText()
        val schemeText = scheme.readText()
        assertTrue(projectText.contains("productName = HostUmbrella;"))
        assertTrue(projectText.contains("Config.json in Resources"))
        assertTrue(schemeText.contains("lokal-prebuild.sh"))
        assertTrue(schemeText.contains("EnvironmentBuildable"))
        sync()
        assertEquals(projectText, pbxproj.readText())
        assertEquals(schemeText, scheme.readText())
        patchXcodeProjectIfConfigured(project, bundle.path, "HostSdkUmbrella", listOf(resource.path))
        assertTrue(pbxproj.readText().contains("productName = HostSdkUmbrella;"))
        assertFalse(pbxproj.readText().contains("HostUmbrella"))
        val upgraded = pbxproj.readText()
        patchXcodeProjectIfConfigured(project, bundle.path, "HostSdkUmbrella", listOf(resource.path))
        assertEquals(upgraded, pbxproj.readText())
    }

    @Test
    fun `the umbrella can't share its name with the framework`() = withProject { project ->
        val failure = assertFailsWith<IllegalArgumentException> {
            writePackageSwift(project, GENERATED_PACKAGE_NAME, GENERATED_PACKAGE_NAME, "15.0", emptyList(), emptyList())
        }
        assertTrue(failure.message.orEmpty().contains("must not share its name"))
    }

    @Test
    fun `dispatcher removes stale steps when contributors change and removes empty directory`() = withProject { project ->
        writePrebuildDispatcher(project, listOf(PrebuildStep("00-old", "true")))
        val dispatcher = assertNotNull(writePrebuildDispatcher(project, listOf(PrebuildStep("00-current", "true"))))
        val directory = File(dispatcher.parentFile, "prebuild.d")
        assertEquals(listOf("00-current.sh"), assertNotNull(directory.listFiles()).map { it.name })
        assertEquals(null, writePrebuildDispatcher(project, emptyList()))
        assertFalse(directory.exists())
        assertFalse(dispatcher.exists())
    }

    @Test
    fun `invalid prebuild names fail before changing existing output`() = withProject { project ->
        val dispatcher = assertNotNull(writePrebuildDispatcher(project, listOf(PrebuildStep("00-valid", "true"))))
        val original = dispatcher.readText()
        listOf("", ".", "..", "../escape", "/absolute", "nested/step", "nested\\step", "bad\nname").forEach { name ->
            val failure = assertFailsWith<IllegalArgumentException> {
                writePrebuildDispatcher(project, listOf(PrebuildStep(name, "false")))
            }
            assertTrue(failure.message.orEmpty().contains("Invalid Lokal Core SDK pre-build step name"))
            assertEquals(original, dispatcher.readText())
            assertTrue(File(dispatcher.parentFile, "prebuild.d/00-valid.sh").isFile)
        }
    }

    @Test
    fun `a prebuild step gets no input, so one that reads it ends while the build's own input stays open`() = withProject { project ->
        val read = File(project.projectDir, "read.txt")
        val dispatcher = assertNotNull(
            writePrebuildDispatcher(project, listOf(PrebuildStep("00-reads-input", "cat > '${read.path}'"))),
        )
        // The process's input is a pipe that this test never writes to or closes, as a CI tool's can be.
        val process = ProcessBuilder("sh", dispatcher.path).redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "The step waited for input that never ends")
            assertEquals(0, process.exitValue())
            assertEquals("", read.readText())
        } finally {
            process.destroyForcibly()
        }
    }

    @Test
    fun `Swift source paths resolve against the host project`() = withProject { project ->
        val source = File(project.projectDir, "bridge/nested/Bridge.swift").apply {
            parentFile.mkdirs()
            writeText("import Foundation\n")
        }
        writePackageSwift(project, "Host", "HostUmbrella", "15.0", emptyList(),
            listOf(SourceTarget("NativeBridge", "bridge", emptyList())))
        val copied = project.layout.buildDirectory.file("lokal/LokalSdkUmbrella/Sources/NativeBridge/nested/Bridge.swift").get().asFile
        assertEquals(source.readText(), copied.readText())
    }

    private fun framework(project: Project, variant: String, contents: String): File =
        File(project.layout.buildDirectory.get().asFile, "XCFrameworks/$variant/Host.xcframework/Host.framework/Host").apply {
            parentFile.mkdirs()
            writeText(contents)
            setLastModified(1000L)
        }

    private fun withProject(block: (Project) -> Unit) {
        val directory = Files.createTempDirectory("lokal-build-tools-test").toFile()
        try {
            block(ProjectBuilder.builder().withProjectDir(directory).build())
        } finally {
            directory.deleteRecursively()
        }
    }

    companion object {
        internal val PROJECT = """
            // !$*UTF8*$!
            {
            objectVersion = 56;
            objects = {
            /* Begin PBXNativeTarget section */
                    AAAAAAAAAAAAAAAAAAAAAAAA /* Host */ = {
                        isa = PBXNativeTarget;
                        buildPhases = (
                            BBBBBBBBBBBBBBBBBBBBBBBB /* Frameworks */,
                            CCCCCCCCCCCCCCCCCCCCCCCC /* Resources */,
                        );
                        name = Host;
                        productType = "com.apple.product-type.application";
                    };
            /* End PBXNativeTarget section */
            /* Begin PBXFrameworksBuildPhase section */
                    BBBBBBBBBBBBBBBBBBBBBBBB /* Frameworks */ = {
                        isa = PBXFrameworksBuildPhase;
                        files = (
                        );
                    };
            /* End PBXFrameworksBuildPhase section */
            /* Begin PBXResourcesBuildPhase section */
                    CCCCCCCCCCCCCCCCCCCCCCCC /* Resources */ = {
                        isa = PBXResourcesBuildPhase;
                        files = (
                        );
                    };
            /* End PBXResourcesBuildPhase section */
            /* Begin PBXProject section */
                    DDDDDDDDDDDDDDDDDDDDDDDD /* Project object */ = {
                        isa = PBXProject;
                        mainGroup = EEEEEEEEEEEEEEEEEEEEEEEE;
                    };
            /* End PBXProject section */
            /* Begin PBXGroup section */
                    EEEEEEEEEEEEEEEEEEEEEEEE /* Main */ = {
                        isa = PBXGroup;
                        children = (
                        );
                    };
            /* End PBXGroup section */
                };
                rootObject = DDDDDDDDDDDDDDDDDDDDDDDD /* Project object */;
            }
        """.trimIndent().replace("    ", "\t")

        private val SCHEME = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Scheme version="1.3">
               <BuildAction parallelizeBuildables="YES">
                  <BuildActionEntries>
                     <BuildActionEntry buildForRunning="YES">
                        <BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="AAAAAAAAAAAAAAAAAAAAAAAA" BuildableName="Host.app" BlueprintName="Host" ReferencedContainer="container:Host.xcodeproj"/>
                     </BuildActionEntry>
                  </BuildActionEntries>
               </BuildAction>
            </Scheme>
        """.trimIndent()
    }
}

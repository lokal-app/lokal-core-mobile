package com.lokalapps.sdk.core.buildtools.record

import com.lokalapps.sdk.core.buildtools.BundledResource
import com.lokalapps.sdk.core.buildtools.HostContribution
import com.lokalapps.sdk.core.buildtools.HostIntegrationTest
import com.lokalapps.sdk.core.buildtools.InfoPlistEntries
import com.lokalapps.sdk.core.buildtools.IosHostConfiguration
import com.lokalapps.sdk.core.buildtools.ModuleContribution
import com.lokalapps.sdk.core.buildtools.PrebuildStep
import com.lokalapps.sdk.core.buildtools.contributions.collectHostRequirements
import com.lokalapps.sdk.core.buildtools.prebuild.writePrebuildDispatcher
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosHostRecordSyncTest {
    private val calling = listOf(
        InfoPlistEntries(
            arrays = mapOf("UIBackgroundModes" to listOf("audio", "voip")),
            strings = mapOf("NSMicrophoneUsageDescription" to "The microphone is used for voice calls."),
        ),
    )
    private val payment = listOf(InfoPlistEntries(queriesSchemes = listOf("upi")), BundledResource("ios/Config.json"))

    @Test fun `everything added is recorded, and cleaning leaves each file as it started`() = host { host ->
        host.sync("calling/core" to calling, "payment/shared" to payment)

        val record = assertNotNull(host.record())
        assertEquals("1.0", record.writtenBy)
        assertEquals(":", record.host)
        val plist = record.infoPlists.single()
        assertEquals("Host/Info.plist", plist.path)
        assertEquals(ArrayRecord(true, listOf(ValueRecord("audio", "calling/core", "1.0"), ValueRecord("voip", "calling/core", "1.0"))), plist.arrays["UIBackgroundModes"])
        assertEquals(ValueRecord("upi", "payment/shared", "1.0"), plist.arrays.getValue("LSApplicationQueriesSchemes").values.single())
        assertEquals(ValueRecord("The microphone is used for voice calls.", "calling/core", "1.0"), plist.strings["NSMicrophoneUsageDescription"])
        val xcode = record.xcodeProjects.single()
        assertEquals("Host.xcodeproj", xcode.path)
        val pkg = xcode.packages.single()
        assertEquals("Host", pkg.target)
        assertEquals(Triple("HostUmbrella", "core", "1.0"), Triple(pkg.product, pkg.from, pkg.addedBy))
        listOf(pkg.buildFile, pkg.packageReference, pkg.productDependency).forEach { assertTrue(host.pbxproj.readText().contains(it)) }
        assertEquals(setOf("packageReferences", "packageProductDependencies"), pkg.createdArrays.map { it.key }.toSet())
        val resource = record.resources.single()
        assertEquals("Config.json", resource.path)
        assertEquals("payment/shared", resource.from)
        val ids = resource.xcode.single()
        assertEquals("Host.xcodeproj" to "Host", ids.project to ids.target)
        assertTrue(ids.createdFileReference && ids.groupEntry && ids.createdBuildFile)
        val scheme = record.schemes.single()
        assertEquals("Host.xcodeproj/xcshareddata/xcschemes/Host.xcscheme" to true, scheme.path to scheme.createdPreActions)
        val action = scheme.preActions.single()
        assertEquals(Triple("Lokal SDK build tools prebuild", "core", "1.0"), Triple(action.title, action.from, action.addedBy))
        assertTrue(action.script.startsWith("\"\$SRCROOT/") && action.script.endsWith("/lokal-prebuild.sh\""), action.script)
        assertTrue(host.recordFile.readText().startsWith("{\n  \"note\": \"Written by Lokal Core's build plugin."))
        assertTrue(host.recordFile.readText().contains("\n  \"format\": 1,\n  \"platform\": \"ios\",\n"))
        assertTrue(host.recordFile.readText().contains("\"key\": \"UIBackgroundModes\",\n          \"type\": \"array\","))

        assertTrue(cleanIosHost(host.directory) {})
        assertEquals(PLIST, host.plist.readText())
        assertEquals(HostIntegrationTest.PROJECT, host.pbxproj.readText())
        assertEquals(SCHEME, host.scheme.readText())
        assertFalse(File(host.directory, "Config.json").exists())
        assertFalse(host.recordFile.exists())
        assertFalse(cleanIosHost(host.directory) {})
    }

    @Test fun `a second sync changes no file, and a newer plugin that changes nothing leaves the record alone`() = host { host ->
        host.sync("calling/core" to calling, "payment/shared" to payment)
        val files = listOf(host.plist, host.pbxproj, host.scheme, host.recordFile)
        val once = files.map { it.readText() }
        host.sync("calling/core" to calling, "payment/shared" to payment)
        host.sync("calling/core" to calling, "payment/shared" to payment, version = "2.0")
        assertEquals(once, files.map { it.readText() })
    }

    @Test fun `each entry keeps the version that added it, and goes when nothing asks for it`() = host { host ->
        host.sync("calling/core" to listOf(InfoPlistEntries(arrays = mapOf("UIBackgroundModes" to listOf("voip")))), version = "1.0")
        host.sync("calling/core" to listOf(InfoPlistEntries(arrays = mapOf("UIBackgroundModes" to listOf("voip", "audio")))), version = "2.0")
        val record = assertNotNull(host.record())
        assertEquals("2.0", record.writtenBy)
        assertEquals(
            listOf(ValueRecord("audio", "calling/core", "2.0"), ValueRecord("voip", "calling/core", "1.0")),
            record.infoPlists.single().arrays.getValue("UIBackgroundModes").values,
        )

        host.sync("other/core" to listOf(InfoPlistEntries(arrays = mapOf("UIBackgroundModes" to listOf("audio")))), version = "3.0")
        assertFalse(host.plist.readText().contains("voip"))
        assertEquals(listOf(ValueRecord("audio", "other/core", "2.0")), assertNotNull(host.record()).infoPlists.single().arrays.getValue("UIBackgroundModes").values)

        host.sync(version = "3.0")
        assertEquals(PLIST, host.plist.readText())
        assertTrue(assertNotNull(host.record()).infoPlists.isEmpty())
    }

    @Test fun `what the app had itself, or changed since, is never recorded or removed`() = host { host ->
        host.plist.writeText(PLIST.replace("</dict>", "\t<key>UIBackgroundModes</key>\n\t<array>\n\t\t<string>fetch</string>\n\t</array>\n</dict>"))
        host.sync("calling/core" to listOf(InfoPlistEntries(
            arrays = mapOf("UIBackgroundModes" to listOf("fetch", "audio")),
            strings = mapOf("NSMicrophoneUsageDescription" to "SDK wording"),
        )))
        val plist = assertNotNull(host.record()).infoPlists.single()
        assertEquals(ArrayRecord(false, listOf(ValueRecord("audio", "calling/core", "1.0"))), plist.arrays["UIBackgroundModes"])

        host.plist.writeText(host.plist.readText().replace("SDK wording", "App wording"))
        host.sync()
        val text = host.plist.readText()
        assertTrue(text.contains("\t<key>UIBackgroundModes</key>\n\t<array>\n\t\t<string>fetch</string>\n\t</array>\n"), text)
        assertFalse(text.contains("audio"))
        assertTrue(text.contains("App wording"))
        assertTrue(assertNotNull(host.record()).infoPlists.isEmpty())
    }

    @Test fun `SDKs that word a usage description differently stop the build until the app writes its own`() = host { host ->
        fun describes(text: String) = listOf(InfoPlistEntries(strings = mapOf("NSMicrophoneUsageDescription" to text)))
        host.sync("calling/core" to describes("Used for voice calls."))
        // The text calling's sync added is the plugin's, not the app's: a second SDK with other wording stops the build.
        val before = host.plist.readText()
        val failure = assertFailsWith<GradleException> {
            host.sync("calling/core" to describes("Used for voice calls."), "notes/core" to describes("Used for voice notes."))
        }
        assertTrue(failure.message.orEmpty().startsWith("calling/core and notes/core word NSMicrophoneUsageDescription differently:\n" +
            "- calling/core: \"Used for voice calls.\"\n- notes/core: \"Used for voice notes.\""), failure.message)
        assertEquals(before, host.plist.readText())

        // The app's own text settles it: the build goes on, and the key is the app's, no longer recorded.
        host.plist.writeText(before.replace("Used for voice calls.", "Used for voice calls and notes."))
        host.sync("calling/core" to describes("Used for voice calls."), "notes/core" to describes("Used for voice notes."))
        assertTrue(host.plist.readText().contains("<string>Used for voice calls and notes.</string>"))
        assertNull(host.record()?.infoPlists?.singleOrNull()?.strings?.get("NSMicrophoneUsageDescription"))
    }

    @Test fun `a resource nothing asks for is taken out and the package stays`() = host { host ->
        host.sync("payment/shared" to payment)
        host.sync("payment/shared" to listOf(InfoPlistEntries(queriesSchemes = listOf("upi"))))
        val text = host.pbxproj.readText()
        assertFalse(text.contains("Config.json"))
        assertFalse(text.contains("PBXFileReference"))
        assertTrue(text.contains("XCLocalSwiftPackageReference"))
        assertFalse(File(host.directory, "Config.json").exists())
        val record = assertNotNull(host.record())
        assertTrue(record.resources.isEmpty())
        assertTrue(record.xcodeProjects.single().packages.isNotEmpty())
    }

    @Test fun `a resource the app already referenced keeps its reference`() = host { host ->
        host.sync("payment/shared" to payment)
        val wired = host.pbxproj.readText()
        cleanIosHost(host.directory) {}
        File(host.directory, "Config.json").writeText("{}") // The module writes it again.
        // The app adds the same file to its navigator by hand: only the build membership is the plugin's.
        val reference = Regex("""\t\t([0-9A-F]{24}) /\* Config\.json \*/ = \{isa = PBXFileReference;[^\n]*\n""").find(wired)!!
        host.pbxproj.writeText(host.pbxproj.readText()
            .replace("/* Begin PBXGroup section */", "/* Begin PBXFileReference section */\n${reference.value}/* End PBXFileReference section */\n/* Begin PBXGroup section */")
            .replace("\t\t\tisa = PBXGroup;\n\t\t\tchildren = (\n", "\t\t\tisa = PBXGroup;\n\t\t\tchildren = (\n\t\t\t\t${reference.groupValues[1]} /* Config.json */,\n"))
        val byHand = host.pbxproj.readText()
        host.sync("payment/shared" to payment)
        val resource = assertNotNull(host.record()).resources.single().xcode.single()
        assertFalse(resource.createdFileReference || resource.groupEntry)
        assertTrue(resource.createdBuildFile)
        cleanIosHost(host.directory) {}
        assertEquals(byHand, host.pbxproj.readText())
    }

    @Test fun `removing the Info plist setting cleans the plist that was recorded`() = host { host ->
        host.sync("calling/core" to calling)
        host.configuration.infoPlist = null
        host.sync("calling/core" to calling)
        assertEquals(PLIST, host.plist.readText())
        val record = assertNotNull(host.record())
        assertTrue(record.infoPlists.isEmpty())
        record.xcodeProjects.single()
    }

    @Test fun `a record moves with the configuration that locates it`() = host { host ->
        host.sync("calling/core" to calling)
        host.configuration.xcodeProject = null
        host.sync("calling/core" to calling)
        assertFalse(host.recordFile.exists())
        assertEquals(HostIntegrationTest.PROJECT, host.pbxproj.readText())
        assertEquals(SCHEME, host.scheme.readText(), host.scheme.readText())
        val moved = assertNotNull(readHostRecord(host.plist.parentFile))
        assertEquals("Info.plist", moved.infoPlists.single().path)
        assertTrue(moved.xcodeProjects.isEmpty())
        assertTrue(moved.schemes.isEmpty())
    }

    @Test fun `a record from a newer format stops the build before any file changes`() = host { host ->
        host.recordFile.writeText("""{"format": 2, "writtenBy": "9.0", "host": ":"}""")
        val failure = assertFailsWith<GradleException> { host.sync("calling/core" to calling) }
        assertTrue(failure.message.orEmpty().contains("newer Lokal Core plugin (9.0"), failure.message)
        assertEquals(PLIST, host.plist.readText())
        assertEquals(HostIntegrationTest.PROJECT, host.pbxproj.readText())
    }

    @Test fun `another platform's record stops the build before any file changes`() = host { host ->
        host.recordFile.writeText("""{"format": 1, "platform": "android", "writtenBy": "1.0", "host": ":"}""")
        val failure = assertFailsWith<GradleException> { host.sync("calling/core" to calling) }
        assertTrue(failure.message.orEmpty().contains("describes the app's android files"), failure.message)
        assertEquals(PLIST, host.plist.readText())
    }

    @Test fun `a record from before the platform field gets it on the next sync`() = host { host ->
        host.sync("calling/core" to calling)
        host.recordFile.writeText(host.recordFile.readText().replace("  \"platform\": \"ios\",\n", ""))
        assertNotNull(host.record())
        host.sync("calling/core" to calling)
        assertTrue(host.recordFile.readText().contains("\"platform\": \"ios\""))
    }

    @Test fun `a pre-action is taken out by what was recorded, even under an older title`() = host { host ->
        host.sync("calling/core" to calling)
        // As written by a version that titled the action differently.
        host.scheme.writeText(host.scheme.readText().replace("Lokal SDK build tools prebuild", "Lokal Calling SDK prebuild"))
        host.recordFile.writeText(host.recordFile.readText().replace("Lokal SDK build tools prebuild", "Lokal Calling SDK prebuild"))
        host.sync("calling/core" to calling)
        assertEquals("Lokal Calling SDK prebuild", assertNotNull(host.record()).schemes.single().preActions.single().title)

        host.configuration.schemes = emptyList()
        host.sync("calling/core" to calling)
        assertEquals(SCHEME, host.scheme.readText())
        assertTrue(assertNotNull(host.record()).schemes.isEmpty())
    }

    @Test fun `an Info plist value of a type this plugin can't take out stops the build`() = host { host ->
        host.sync("calling/core" to calling)
        host.recordFile.writeText(host.recordFile.readText().replace("\"type\": \"string\"", "\"type\": \"boolean\""))
        val failure = assertFailsWith<GradleException> { host.sync("calling/core" to calling) }
        assertTrue(failure.message.orEmpty().contains("with type 'boolean'"), failure.message)
    }

    @Test fun `another module's record stops the build`() = host { host ->
        host.sync("calling/core" to calling)
        host.recordFile.writeText(host.recordFile.readText().replace("\"host\": \":\"", "\"host\": \":other\""))
        val failure = assertFailsWith<GradleException> { host.sync("calling/core" to calling) }
        assertTrue(failure.message.orEmpty().contains("belongs to the Gradle module ':other'"), failure.message)
    }

    @Test fun `a bundled file is its module's, recorded and deleted when nothing lists it`() = host { host ->
        val config = File(host.directory, "Config.json")
        host.sync("payment/gateway" to payment, version = "1.0")
        host.sync("payment/gateway" to payment, version = "2.0")
        val resource = assertNotNull(host.record()).resources.single()
        assertEquals("Config.json" to "1.0", resource.path to resource.addedBy)

        host.sync()
        assertFalse(config.exists())
        assertFalse(host.pbxproj.readText().contains("Config.json"))
        assertTrue(assertNotNull(host.record()).resources.isEmpty())
    }

    @Test fun `without an Xcode project a bundled file is still recorded and deleted`() = host { host ->
        host.configuration.xcodeProject = null
        val config = File(host.directory, "Config.json")
        host.sync("payment/gateway" to payment)
        assertEquals(HostIntegrationTest.PROJECT, host.pbxproj.readText())
        val record = assertNotNull(readHostRecord(host.plist.parentFile))
        assertTrue(record.xcodeProjects.isEmpty())
        assertEquals(ResourceRecord("../Config.json", "payment/gateway", "1.0"), record.resources.single())

        host.sync()
        assertFalse(config.exists())
        assertFalse(recordFile(host.plist.parentFile).exists())
    }

    @Test fun `the clean task takes out everything and the record`() = host { host ->
        host.sync("calling/core" to calling, "payment/shared" to payment)
        val task = host.project.tasks.register(CLEAN_TASK_NAME, CleanIosHost::class.java) {
            it.recordDirectories.set(recordDirectories(host.project, host.configuration).map { directory -> directory.path })
        }.get()
        task.clean()
        assertEquals(PLIST, host.plist.readText())
        assertEquals(HostIntegrationTest.PROJECT, host.pbxproj.readText())
        assertEquals(SCHEME, host.scheme.readText())
        assertFalse(host.recordFile.exists())
        task.clean() // Nothing left: says so and changes nothing.
    }

    @Test fun `the record reads back as it was written`() {
        val record = HostRecord(
            writtenBy = "1.0", host = ":app",
            infoPlists = listOf(
                InfoPlistRecord("App/Info.plist", mapOf("K" to ArrayRecord(true, listOf(ValueRecord("a \"quoted\"\nvalue", "m/x", "0.9")))), mapOf("S" to ValueRecord("v", "m/y", "1.0"))),
                InfoPlistRecord("Extension/Info.plist", strings = mapOf("T" to ValueRecord("w", "m/z", "1.0"))),
            ),
            xcodeProjects = listOf(
                XcodeProjectRecord(
                    "App.xcodeproj",
                    listOf(PackageRecord("App", "../build/lokal/P", "P", "core", "1.0", "A".repeat(24), "B".repeat(24), "C".repeat(24), listOf(CreatedArray("D".repeat(24), "packageReferences")))),
                ),
            ),
            schemes = listOf(
                SchemeRecord(
                    "App.xcodeproj/xcshareddata/xcschemes/App.xcscheme", false,
                    listOf(PreActionRecord("Lokal SDK build tools prebuild", "\"\$SRCROOT/../build/lokal/P/lokal-prebuild.sh\"", "core", "1.0")),
                ),
            ),
            resources = listOf(
                ResourceRecord("../Other.json", "m/y", "0.9"),
                ResourceRecord(
                    "Config.json", "m/x", "1.0",
                    listOf(
                        ResourceXcode("App.xcodeproj", "App", "E".repeat(24), true, true, null, false),
                        ResourceXcode("App.xcodeproj", "App Staging", "F".repeat(24), false, false, "0".repeat(24), true),
                    ),
                ),
            ),
        )
        val directory = Files.createTempDirectory("lokal-record-test").toFile()
        try {
            assertTrue(writeHostRecord(directory, record))
            assertFalse(writeHostRecord(directory, record))
            assertEquals(record, readHostRecord(directory))
            assertTrue(writeHostRecord(directory, HostRecord("1.0", ":app")))
            assertFalse(recordFile(directory).exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    private class Host(val project: Project) {
        val directory = File(project.projectDir, "ios")
        val bundle = File(directory, "Host.xcodeproj")
        val pbxproj = File(bundle, "project.pbxproj").apply { parentFile.mkdirs(); writeText(HostIntegrationTest.PROJECT) }
        val scheme = File(bundle, "xcshareddata/xcschemes/Host.xcscheme").apply { parentFile.mkdirs(); writeText(SCHEME) }
        val plist = File(directory, "Host/Info.plist").apply { parentFile.mkdirs(); writeText(PLIST) }
        val recordFile = recordFile(directory)
        val configuration = IosHostConfiguration().apply {
            xcodeProject = "ios/Host.xcodeproj"
            infoPlist = "ios/Host/Info.plist"
        }
        private val dispatcher = assertNotNull(writePrebuildDispatcher(project, listOf(PrebuildStep("00-prepare", "true"))))

        init { File(directory, "Config.json").writeText("{}") }

        fun sync(vararg modules: Pair<String, List<HostContribution>>, version: String = "1.0") = syncIosHostFiles(
            project, configuration, "HostUmbrella",
            collectHostRequirements(modules.map { (id, contributions) -> ModuleContribution(id, contributions) }), dispatcher, version,
        )

        fun record(): HostRecord? = readHostRecord(directory)
    }

    private fun host(block: (Host) -> Unit) {
        val directory = Files.createTempDirectory("lokal-record-test").toFile()
        try {
            block(Host(ProjectBuilder.builder().withProjectDir(directory).build()))
        } finally {
            directory.deleteRecursively()
        }
    }

    private companion object {
        val PLIST = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            <plist version="1.0">
            <dict>
            	<key>CFBundleName</key>
            	<string>Host</string>
            </dict>
            </plist>
        """.trimIndent() + "\n"

        val SCHEME = """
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

package com.lokalapps.sdk.core.buildtools.xcode

import com.lokalapps.sdk.core.buildtools.InfoPlistEntries
import org.gradle.api.GradleException
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class InfoPlistPatcherTest {
    private val header = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
        <plist version="1.0">
    """.trimIndent()

    private fun plist(dict: String) = "$header\n<dict>\n$dict</dict>\n</plist>\n"

    private fun withPlist(content: String, block: (File) -> Unit) {
        val directory = Files.createTempDirectory("lokal-plist-test").toFile()
        try { block(File(directory, "Info.plist").apply { writeText(content) }) }
        finally { directory.deleteRecursively() }
    }

    @Test fun `adds a new array and a missing string using the plist's own indentation`() =
        withPlist(plist("\t<key>CFBundleName</key>\n\t<string>Host</string>\n")) { file ->
            val added = mergeInfoPlist(file, InfoPlistEntries(
                arrays = mapOf("UIBackgroundModes" to listOf("audio")),
                strings = mapOf("NSMicrophoneUsageDescription" to "Talk to people"),
            ))
            assertEquals(2, added)
            assertTrue(file.readText().contains(
                "<dict>\n" +
                    "\t<key>CFBundleName</key>\n\t<string>Host</string>\n" +
                    "\t<key>UIBackgroundModes</key>\n\t<array>\n\t\t<string>audio</string>\n\t</array>\n" +
                    "\t<key>NSMicrophoneUsageDescription</key>\n\t<string>Talk to people</string>\n" +
                    "</dict>",
            ), file.readText())
        }

    @Test fun `adds only missing values to an existing array and keeps the app's values`() =
        withPlist(plist("\t<key>UIBackgroundModes</key>\n\t<array>\n\t\t<string>fetch</string>\n\t</array>\n")) { file ->
            assertEquals(1, mergeInfoPlist(file, InfoPlistEntries(arrays = mapOf("UIBackgroundModes" to listOf("audio", "fetch")))))
            assertTrue(file.readText().contains(
                "\t<array>\n\t\t<string>fetch</string>\n\t\t<string>audio</string>\n\t</array>",
            ), file.readText())
        }

    @Test fun `never replaces a string the app already set, and leaves the file untouched`() {
        val original = plist("\t<key>NSMicrophoneUsageDescription</key>\n\t<string>App wording</string>\n")
        withPlist(original) { file ->
            assertEquals(0, mergeInfoPlist(file, InfoPlistEntries(strings = mapOf("NSMicrophoneUsageDescription" to "SDK wording"))))
            assertEquals(original, file.readText())
        }
    }

    @Test fun `merging the same entries twice changes nothing the second time`() =
        withPlist(plist("\t<key>CFBundleName</key>\n\t<string>Host</string>\n")) { file ->
            val entries = InfoPlistEntries(arrays = mapOf("UIBackgroundModes" to listOf("audio")))
            mergeInfoPlist(file, entries)
            val once = file.readText()
            assertEquals(0, mergeInfoPlist(file, entries))
            assertEquals(once, file.readText())
        }

    @Test fun `a key that holds something other than an array fails clearly`() =
        withPlist(plist("\t<key>UIBackgroundModes</key>\n\t<string>audio</string>\n")) { file ->
            val error = assertFailsWith<GradleException> {
                mergeInfoPlist(file, InfoPlistEntries(arrays = mapOf("UIBackgroundModes" to listOf("audio"))))
            }
            assertTrue(error.message.orEmpty().contains("UIBackgroundModes"))
        }
}

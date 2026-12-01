package com.lokalapps.sdk.core.buildtools.usage

import org.gradle.testfixtures.ProjectBuilder
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LibrariesBuiltOnCoreTest {
    @Test fun `libraries that reach Core, directly or through another library, are the ones checked`() {
        val root = Files.createTempDirectory("lokal-core-usage-graph-test").toFile()
        try {
            val repository = File(root, "repo")
            fun pom(group: String, name: String, vararg dependencies: String) =
                File(repository, "${group.replace('.', '/')}/$name/1.0/$name-1.0.pom").apply {
                    parentFile.mkdirs()
                    val listed = dependencies.joinToString("") { it.split(':').let { (g, n) -> "<dependency><groupId>$g</groupId><artifactId>$n</artifactId><version>1.0</version></dependency>" } }
                    writeText(
                        """<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>""" +
                            "<groupId>$group</groupId><artifactId>$name</artifactId><version>1.0</version><packaging>pom</packaging>" +
                            "<dependencies>$listed</dependencies></project>",
                    )
                }
            pom(CORE_GROUP, "core-identity")
            pom(CORE_GROUP, "core-runtime", "$CORE_GROUP:core-identity")
            pom("com.example", "sdk", "$CORE_GROUP:core-runtime")
            pom("com.example", "sdk-ui", "com.example:sdk", "com.example:unrelated")
            pom("com.example", "unrelated")
            val project = ProjectBuilder.builder().withProjectDir(File(root, "app")).build()
            project.repositories.maven { it.url = repository.toURI() }
            val classpath = project.configurations.create("debugRuntimeClasspath")
            listOf("com.example:sdk-ui:1.0", "com.example:unrelated:1.0").forEach { project.dependencies.add(classpath.name, it) }
            assertEquals(setOf("com.example:sdk:1.0", "com.example:sdk-ui:1.0"), librariesBuiltOnCore(classpath.incoming.resolutionResult.root))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun `the mode is fail unless the build sets it, and an unknown one is refused`() {
        assertEquals("fail", ProjectBuilder.builder().build().coreApiCheckMode())
        val root = Files.createTempDirectory("lokal-core-usage-mode-test").toFile()
        try {
            File(root, "gradle.properties").writeText("$API_CHECK_PROPERTY=Warn\n")
            assertEquals("warn", ProjectBuilder.builder().withProjectDir(root).build().coreApiCheckMode())
            File(root, "gradle.properties").writeText("$API_CHECK_PROPERTY=strict\n")
            assertFailsWith<IllegalArgumentException> { ProjectBuilder.builder().withProjectDir(root).build().coreApiCheckMode() }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun `a failure names the way to build anyway as a dangerous workaround`() {
        assertEquals(
            "Something is missing.\n\n☠️  DANGEROUS WORKAROUND: lokal.core.apiCheck=warn in gradle.properties builds the app anyway, and " +
                "it WILL CRASH for users when it reaches the code above.\n    Only set it if you are sure this report is wrong, and tell the Lokal Core team.",
            withWayOut("Something is missing."),
        )
        assertTrue(withWayOut("A module isn't listed.", Danger.APP_STORE_REJECTION).contains("App Store Connect WILL REJECT it"))
    }

    @Test fun `the warning logged with the workaround set opens with a skull beside DANGER and says not to ship`() {
        val warning = dangerousWarning("Something is missing.")
        assertEquals(
            listOf(
                "     ______",
                "  .-\"      \"-.",
                " /            \\      ____    _    _   _  ____ _____ ____",
                "|              |    |  _ \\  / \\  | \\ | |/ ___| ____|  _ \\",
                "|,  .-.  .-.  ,|    | | | |/ _ \\ |  \\| | |  _|  _| | |_) |",
                "| )(__/  \\__)( |    | |_| / ___ \\| |\\  | |_| | |___|  _ <",
                "|/     /\\     \\|    |____/_/   \\_\\_| \\_|\\____|_____|_| \\_\\",
                "(_     ^^     _)",
                " \\__|IIIIII|__/     THIS APP WILL CRASH",
                "  | \\IIIIII/ |      lokal.core.apiCheck=warn is a dangerous workaround",
                "  \\          /",
                "   `--------`",
                "",
                "lokal.core.apiCheck=warn is set, so the build goes on with a known problem in it.",
                "",
                "Something is missing.",
                "",
                "Do not ship this build. Remove lokal.core.apiCheck=warn from gradle.properties once the app's Core or the SDK is fixed.",
            ),
            warning.lines(),
        )
        assertTrue(dangerousWarning("A module isn't listed.", Danger.APP_STORE_REJECTION).contains("    APP STORE CONNECT WILL REJECT THIS APP\n"))
    }

    @Test fun `in a React Native app the workaround is named as the option in app json`() {
        val root = Files.createTempDirectory("lokal-core-usage-workaround-test").toFile()
        try {
            assertEquals(Workaround.GRADLE, ProjectBuilder.builder().withProjectDir(root).build().coreApiWorkaround())
            File(root, "gradle.properties").writeText("$API_CHECK_FROM_APP_JSON_PROPERTY=true\n")
            assertEquals(Workaround.APP_JSON, ProjectBuilder.builder().withProjectDir(root).build().coreApiWorkaround())
        } finally {
            root.deleteRecursively()
        }
        val failure = withWayOut("Something is missing.", workaround = Workaround.APP_JSON)
        assertTrue(failure.contains("☠️  DANGEROUS WORKAROUND: \"nativeApiCheck\": \"warn\" in @lokal-app/react-native-core's options in app.json builds the app anyway"), failure)
        val warning = dangerousWarning("Something is missing.", workaround = Workaround.APP_JSON)
        assertTrue(warning.contains("\"nativeApiCheck\": \"warn\" is a dangerous workaround\n"), warning)
        assertTrue(warning.endsWith("Remove \"nativeApiCheck\": \"warn\" from @lokal-app/react-native-core's options in app.json once the app's Core or the SDK is fixed."), warning)
    }
}

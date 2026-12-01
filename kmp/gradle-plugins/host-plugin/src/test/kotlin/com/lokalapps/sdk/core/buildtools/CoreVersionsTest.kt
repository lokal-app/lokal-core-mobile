package com.lokalapps.sdk.core.buildtools

import org.gradle.api.GradleException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreVersionsTest {
    private fun version(text: String) = checkNotNull(CoreVersion.parse(text)) { text }

    @Test fun `versions order as semantic versions`() {
        listOf("0.0.9", "0.1.0-alpha.4", "0.1.0-alpha.10", "0.1.0-beta", "0.1.0-beta.2", "0.1.0", "0.1.1", "0.2.0-alpha.1", "1.0.0", "1.10.0")
            .map(::version).zipWithNext { lower, higher -> assertTrue(lower < higher, "$lower < $higher") }
        assertEquals(version("0.1.0+build.7"), version("0.1.0"))
    }

    @Test fun `a line is the minor version before 1_0 and the major after`() {
        assertEquals("0.1", version("0.1.0-alpha.4").line)
        assertEquals("0.1", version("0.1.9").line)
        assertEquals("1", version("1.4.2").line)
        assertNull(CoreVersion.parse("unspecified"))
        assertNull(CoreVersion.parse("1.0"))
    }

    @Test fun `an SDK built on a newer Core or another line is a problem, an older one on the line is not`() {
        val problems = coreVersionProblems(
            "0.1.0-alpha.4",
            listOf(
                CoreRequest("calling/core", "0.1.0-alpha.3"),
                CoreRequest("payment/shared", "0.1.0-alpha.4"),
                CoreRequest("other/core", "0.1.0-alpha.5"),
                CoreRequest("legacy/core", "0.0.9"),
                CoreRequest("local/core", "unspecified"),
            ),
            "com.lokalapps.sdk.core.host",
        )
        assertEquals(2, problems.size, problems.joinToString("\n"))
        assertTrue(problems[0].startsWith("other/core is built on Lokal Core 0.1.0-alpha.5, newer than this app's Core, 0.1.0-alpha.4"), problems[0])
        assertTrue(problems[1].startsWith("legacy/core is built on Lokal Core 0.0.9, from the 0.0 line, and this app's Core is 0.1.0-alpha.4, from the 0.1 line"), problems[1])
    }

    @Test fun `requests for the same Core are one message`() {
        val one = coreVersionProblems("0.1.0-alpha.4", listOf("a", "b").map { CoreRequest("payment/$it", "0.1.0-alpha.5") }, "plugin")
        assertTrue(one.single().startsWith("payment/a and payment/b are built on Lokal Core 0.1.0-alpha.5"), one.single())
        val many = coreVersionProblems("0.1.0-alpha.4", (1..5).map { CoreRequest("lib$it", "0.1.0-alpha.5") }, "plugin")
        assertTrue(many.single().startsWith("lib1, lib2, lib3 and 2 more are built on"), many.single())
    }

    @Test fun `every request for Core's runtime becomes one for the host plugin's version`() {
        val other = CommonMainDependency("com.example:other:1.0")
        val pinned = pinCoreRuntime(
            listOf(
                ModuleContribution("calling/core", listOf(CommonMainDependency("$CORE_GROUP:$CORE_RUNTIME:0.1.0-alpha.3", DependencyVisibility.API, exportToApple = true), other)),
                ModuleContribution("payment/shared", listOf(CommonMainDependency("$CORE_GROUP:$CORE_RUNTIME:0.1.0-alpha.4", DependencyVisibility.API, exportToApple = true))),
            ),
            applied = "0.1.0-alpha.4",
        )
        assertEquals(
            listOf(
                listOf(CommonMainDependency("$CORE_GROUP:$CORE_RUNTIME:0.1.0-alpha.4", DependencyVisibility.API, exportToApple = true), other),
                listOf(CommonMainDependency("$CORE_GROUP:$CORE_RUNTIME:0.1.0-alpha.4", DependencyVisibility.API, exportToApple = true)),
            ),
            pinned.map { it.contributions },
        )
    }

    @Test fun `an optional Core module comes at the host plugin's version too`() {
        val pinned = pinCoreRuntime(
            listOf(ModuleContribution("calling/core", listOf(
                CommonMainDependency("$CORE_GROUP:$CORE_RUNTIME:0.1.0-alpha.3"),
                CommonMainDependency("$CORE_GROUP:core-permissions-microphone:0.1.0-alpha.3"),
                CommonMainDependency("$CORE_GROUP:core-test-kit:0.1.0-alpha.3"),
            ))),
            applied = "0.1.0-alpha.4",
        )
        assertEquals(
            listOf("$CORE_GROUP:$CORE_RUNTIME:0.1.0-alpha.4", "$CORE_GROUP:core-permissions-microphone:0.1.0-alpha.4", "$CORE_GROUP:core-test-kit:0.1.0-alpha.3"),
            pinned.single().contributions.map { (it as CommonMainDependency).coordinates },
        )
    }

    @Test fun `an SDK that needs a newer Core stops the build`() {
        val failure = assertFailsWith<GradleException> {
            pinCoreRuntime(listOf(ModuleContribution("calling/core", listOf(CommonMainDependency("$CORE_GROUP:$CORE_RUNTIME:0.1.0-alpha.5")))), applied = "0.1.0-alpha.4")
        }
        assertTrue(failure.message.orEmpty().startsWith("Lokal SDKs in this app need a different Lokal Core:\n- calling/core is built on Lokal Core 0.1.0-alpha.5"), failure.message)
    }
}

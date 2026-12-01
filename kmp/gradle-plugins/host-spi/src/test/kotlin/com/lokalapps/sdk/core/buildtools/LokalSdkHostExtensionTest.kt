package com.lokalapps.sdk.core.buildtools

import kotlin.test.*

class LokalSdkHostExtensionTest {
    @Test fun `registration is lazy and combines independent SDKs`() {
        val host = LokalSdkHostExtension()
        var calls = 0
        host.register("alpha") { calls++; listOf(ModuleContribution("alpha/core", emptyList())) }
        host.register("beta") { calls++; listOf(ModuleContribution("beta/core", emptyList())) }
        assertEquals(0, calls)
        assertEquals(listOf("alpha/core", "beta/core"), host.contributions(HostTargets(hasApple = false)).map { it.id })
        assertEquals(2, calls)
        assertFailsWith<IllegalArgumentException> { host.register("alpha") { emptyList() } }
    }

    @Test fun `core permissions add up, once each`() {
        val host = LokalSdkHostExtension()
        assertEquals(emptySet(), host.corePermissions)
        host.corePermissions(CorePermission.MICROPHONE)
        host.corePermissions(CorePermission.MICROPHONE, CorePermission.MICROPHONE)
        assertEquals(setOf(CorePermission.MICROPHONE), host.corePermissions)
    }

    @Test fun `contributor cannot claim another SDK namespace`() {
        val host = LokalSdkHostExtension()
        host.register("alpha") { listOf(ModuleContribution("beta/core", emptyList())) }
        assertFailsWith<IllegalArgumentException> {
            host.contributions(HostTargets(hasApple = false))
        }
    }
}

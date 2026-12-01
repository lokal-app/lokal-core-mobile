package com.lokalapps.sdk.core.permissions

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@OptIn(CoreModuleApi::class)
class ModulePermissionTest {
    private class FakeModule(var state: SystemPermissionState) : PermissionModule {
        var requests = 0
        override suspend fun state() = state
        override suspend fun request(): SystemPermissionState = SystemPermissionState.GRANTED.also { requests++; state = it }
    }

    @Test fun withoutTheModuleItIsUnavailable() = runTest {
        val microphone = ModulePermission(PermissionKind.MICROPHONE, "core-permissions-microphone")
        assertEquals(SystemPermissionState.UNAVAILABLE, microphone.state())
        assertEquals(SystemPermissionState.UNAVAILABLE, microphone.request())
        assertEquals(SystemPermissionState.UNAVAILABLE, microphone.state())
    }

    @Test fun theProvidedModuleAnswers() = runTest {
        val microphone = ModulePermission(PermissionKind.MICROPHONE, "core-permissions-microphone")
        val module = FakeModule(SystemPermissionState.BLOCKED)
        microphone.provided = module
        assertEquals(SystemPermissionState.BLOCKED, microphone.state())
        assertEquals(SystemPermissionState.GRANTED, microphone.request())
        assertEquals(1, module.requests)
        assertEquals(SystemPermissionState.GRANTED, microphone.state())
    }

    @Test fun everyPermissionAModuleAnswersHasASlot() {
        assertEquals(PermissionKind.entries.filter { it.iosModule != null }.toSet(), permissionModules.keys)
        assertEquals("core-permissions-microphone", PermissionKind.MICROPHONE.iosModule)
    }

    @Test fun onlyTheMicrophoneComesFromAModule() {
        val module = FakeModule(SystemPermissionState.GRANTED)
        assertFailsWith<IllegalArgumentException> { Permissions.provide(PermissionKind.NOTIFICATIONS, module) }
        assertFailsWith<IllegalArgumentException> { Permissions.provide(PermissionKind.FULL_SCREEN, module) }
    }
}

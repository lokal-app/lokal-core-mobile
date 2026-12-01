package com.lokalapps.sdk.core.reactnative.kmphost

import com.lokalapps.sdk.core.permissions.Permission
import com.lokalapps.sdk.core.permissions.AppSettings
import com.lokalapps.sdk.core.permissions.FullScreenSetting
import com.lokalapps.sdk.core.permissions.PermissionStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LokalBridgePermissionsTest {
    @Test fun everyPermissionIsFoundByItsName() {
        Permission.entries.forEach { assertEquals<Any>(it, LokalBridgePermissions.named(it.name)) }
    }

    @Test fun anUnknownNameSaysWhichOnesExist() {
        val error = assertFailsWith<IllegalArgumentException> { LokalBridgePermissions.named("microphone") }
        assertTrue("MICROPHONE, NOTIFICATIONS, FULL_SCREEN" in error.message.orEmpty(), error.message)
    }

    @Test fun aStepGoesToJsAndComesBackUnchanged() {
        val steps = listOf<PermissionStep<*>>(
            PermissionStep.ShowDialog(Permission.Microphone),
            PermissionStep.OpenSettings(Permission.FullScreen, FullScreenSetting.XIAOMI_SHOW_ON_LOCK_SCREEN),
            PermissionStep.OpenSettings(Permission.Notifications, AppSettings),
        )
        steps.forEach { assertEquals<Any>(it, LokalBridgePermissions.stepFrom(LokalBridgePermissions.stepJson(it))) }
        assertEquals(
            """{"permission":"MICROPHONE","action":"SHOW_DIALOG"}""",
            LokalBridgePermissions.stepJson(steps[0]),
        )
        assertEquals(
            """{"permission":"FULL_SCREEN","action":"OPEN_SETTINGS","setting":"XIAOMI_SHOW_ON_LOCK_SCREEN"}""",
            LokalBridgePermissions.stepJson(steps[1]),
        )
        assertEquals(
            """{"permission":"NOTIFICATIONS","action":"OPEN_SETTINGS","setting":"APP_SETTINGS"}""",
            LokalBridgePermissions.stepJson(steps[2]),
        )
    }

    @Test fun somethingElseIsNotAStep() {
        listOf(
            "nope",
            "{}",
            """{"permission":"MICROPHONE","action":"WAVE"}""",
            // A settings step always names its setting.
            """{"permission":"MICROPHONE","action":"OPEN_SETTINGS"}""",
            // A setting belongs to its own permission.
            """{"permission":"MICROPHONE","action":"OPEN_SETTINGS","setting":"XIAOMI_SHOW_ON_LOCK_SCREEN"}""",
            """{"permission":"FULL_SCREEN","action":"OPEN_SETTINGS","setting":"APP_SETTINGS"}""",
        ).forEach {
            val error = assertFailsWith<IllegalArgumentException> { LokalBridgePermissions.stepFrom(it) }
            assertTrue("Not a permission step" in error.message.orEmpty(), error.message)
        }
    }
}

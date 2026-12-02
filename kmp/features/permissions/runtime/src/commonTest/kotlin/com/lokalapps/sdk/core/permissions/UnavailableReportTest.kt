package com.lokalapps.sdk.core.permissions

import com.lokalapps.sdk.core.logging.Log
import com.lokalapps.sdk.core.logging.LokalLogger
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(CoreModuleApi::class)
class UnavailableReportTest {
    private val events = mutableListOf<Any>()

    @BeforeTest fun record() {
        unavailableReported.clear()
        Log.setLogger(object : LokalLogger {
            override fun d(tag: String?, forceLog: Boolean, message: () -> String) {}
            override fun i(tag: String?, forceLog: Boolean, message: () -> String) {}
            override fun w(tag: String?, forceLog: Boolean, message: () -> String) { events += "warning" }
            override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) {}
            override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) { events += extras }
        })
    }

    @AfterTest fun reset() {
        Log.setLogger(null)
        unavailableReported.clear()
    }

    @Test fun eachReasonIsOneNonFatalThenWarnings() {
        repeat(2) { unavailablePermission(PermissionKind.MICROPHONE, "not_in_manifest", mapOf("android_permission" to "RECORD_AUDIO")) { "" } }
        unavailablePermission(PermissionKind.MICROPHONE, "not_in_info_plist", mapOf("key" to "NSMicrophoneUsageDescription")) { "" }
        assertEquals(
            listOf(
                mapOf("event" to "permission_unavailable", "permission" to "MICROPHONE", "reason" to "not_in_manifest", "android_permission" to "RECORD_AUDIO"),
                "warning",
                mapOf("event" to "permission_unavailable", "permission" to "MICROPHONE", "reason" to "not_in_info_plist", "key" to "NSMicrophoneUsageDescription"),
            ),
            events,
        )
    }

    @Test fun aMissingModuleIsReportedAsUnavailable() = runTest {
        val microphone = ModulePermission(PermissionKind.MICROPHONE, "core-permissions-microphone")
        assertEquals(SystemPermissionState.UNAVAILABLE, microphone.state())
        assertEquals(SystemPermissionState.UNAVAILABLE, microphone.request())
        assertEquals(
            listOf(
                mapOf("event" to "permission_unavailable", "permission" to "MICROPHONE", "reason" to "module_missing", "module" to "core-permissions-microphone"),
                "warning",
            ),
            events,
        )
    }
}

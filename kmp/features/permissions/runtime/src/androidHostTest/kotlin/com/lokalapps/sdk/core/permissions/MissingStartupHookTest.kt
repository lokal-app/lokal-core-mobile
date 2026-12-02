package com.lokalapps.sdk.core.permissions

import com.lokalapps.sdk.core.logging.Log
import com.lokalapps.sdk.core.logging.LokalLogger
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** In a unit test Core's startup hook never ran, so [HostApp.application] is null, as in an app that removed it. */
class MissingStartupHookTest {
    private val events = mutableListOf<String>()

    @AfterTest fun reset() = Log.setLogger(null)

    /** CORE-102: every later check says the same, so it's reported to the crash reporter once, then only logged. */
    @Test fun theMissingHookIsReportedOnceThenWarned() = runTest {
        AndroidPermissions.hookMissingReported.set(false)
        Log.setLogger(object : LokalLogger {
            override fun d(tag: String?, forceLog: Boolean, message: () -> String) {}
            override fun i(tag: String?, forceLog: Boolean, message: () -> String) {}
            override fun w(tag: String?, forceLog: Boolean, message: () -> String) { events += "warning" }
            override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) {}
            override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) {
                events += "nonFatal " + extras["event"]
            }
        })
        repeat(3) { assertEquals(SystemPermissionState.CAN_ASK, AndroidPermissions.state(PermissionKind.MICROPHONE)) }
        assertEquals(listOf("nonFatal core_startup_hook_missing", "warning", "warning"), events)
    }
}

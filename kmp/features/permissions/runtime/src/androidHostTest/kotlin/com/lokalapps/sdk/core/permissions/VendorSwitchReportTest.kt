package com.lokalapps.sdk.core.permissions

import com.lokalapps.sdk.core.logging.Log
import com.lokalapps.sdk.core.logging.LokalLogger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class VendorSwitchReportTest {
    private val events = mutableListOf<Any>()
    private var reportedCause: Throwable? = null
    private val device = { mapOf("manufacturer" to "Xiaomi", "rom_incremental" to "OS2.0.1.0") }

    @BeforeTest fun record() {
        VendorFullScreen.resetReported()
        Log.setLogger(object : LokalLogger {
            override fun d(tag: String?, forceLog: Boolean, message: () -> String) {}
            override fun i(tag: String?, forceLog: Boolean, message: () -> String) {}
            override fun w(tag: String?, forceLog: Boolean, message: () -> String) { events += "warning" }
            override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) {}
            override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) {
                events += extras
                reportedCause = throwable
            }
        })
    }

    @AfterTest fun reset() {
        Log.setLogger(null)
        VendorFullScreen.resetReported()
    }

    @Test fun anUnreadableSwitchIsReportedOncePerRunWithThePhonesRom() {
        val blocked = NoSuchMethodException("checkOpNoThrow")
        repeat(2) { VendorFullScreen.reportUnreadable(UnreadableSwitch.XIAOMI_SHOW_WHEN_LOCKED, "method_blocked", blocked, device) }
        assertEquals(
            listOf(
                mapOf(
                    "event" to "full_screen_vendor_unreadable", "vendor" to "xiaomi", "switch" to "app_op_10020",
                    "why" to "method_blocked", "manufacturer" to "Xiaomi", "rom_incremental" to "OS2.0.1.0",
                ),
                "warning",
            ),
            events,
        )
        assertSame(blocked, reportedCause)
    }

    @Test fun eachSwitchIsReportedOnItsOwn() {
        VendorFullScreen.reportUnreadable(UnreadableSwitch.XIAOMI_SHOW_WHEN_LOCKED, "failed", device = device)
        VendorFullScreen.reportUnreadable(UnreadableSwitch.VIVO_LOCK_SCREEN, "no_row", device = device)
        assertEquals(listOf("app_op_10020", "control_locked_screen_action"), events.map { (it as Map<*, *>)["switch"] })
    }

    @Test fun aMissingPageIsReportedWithThePhonesRom() {
        VendorFullScreen.reportPageMissing(device)
        assertEquals<List<Any>>(
            listOf(
                mapOf(
                    "event" to "full_screen_vendor_page_missing", "vendor" to VendorFullScreen.vendor.name.lowercase(),
                    "manufacturer" to "Xiaomi", "rom_incremental" to "OS2.0.1.0",
                ),
            ),
            events,
        )
    }
}

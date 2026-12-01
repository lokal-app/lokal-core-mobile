package com.lokalapps.sdk.core.permissions

import kotlin.test.Test
import kotlin.test.assertEquals

class PromptSlotTest {
    private val slot = PromptSlot()
    private val done = mutableListOf<String>()

    @Test fun anOldPromptsLateReportDoesNotFinishANewerOne() {
        val first = slot.open { done += "first" }
        slot.done(first)
        val second = slot.open { done += "second" }
        // The first prompt's screen closes later and reports again.
        slot.done(first)
        assertEquals(listOf("first"), done)
        slot.done(second)
        assertEquals(listOf("first", "second"), done)
    }

    @Test fun aReplacedPromptIsFinishedSoNothingWaitsOnIt() {
        val first = slot.open { done += "first" }
        val second = slot.open { done += "second" }
        assertEquals(listOf("first"), done)
        slot.abandon(first)
        slot.done(second)
        assertEquals(listOf("first", "second"), done)
    }

    @Test fun aPromptOpenedWhileTheLastOneFinishesStaysOpen() {
        var next = 0
        val first = slot.open { next = slot.open { done += "next" } }
        slot.done(first)
        assertEquals(emptyList(), done)
        slot.done(next)
        assertEquals(listOf("next"), done)
    }

    @Test fun anAbandonedPromptIsForgottenUnfinished() {
        val first = slot.open { done += "first" }
        slot.abandon(first)
        slot.done(first)
        assertEquals(emptyList(), done)
    }
}

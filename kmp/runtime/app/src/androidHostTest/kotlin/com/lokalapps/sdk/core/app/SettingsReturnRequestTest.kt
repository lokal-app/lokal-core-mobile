package com.lokalapps.sdk.core.app

import kotlin.test.Test
import kotlin.test.assertEquals

internal class SettingsReturnRequestTest {
    @Test
    fun unrelatedTaskDoesNotCompleteTheSettingsRequest() {
        var returns = 0
        val request = SettingsReturnRequest(7, {}, { returns++ })
        request.pausedOrigin()
        request.resumed(9)
        assertEquals(0, returns)
        request.resumed(7)
        assertEquals(1, returns)
    }

    @Test
    fun replacementActivityInTheOriginTaskReturnsWithoutClassMatching() {
        val events = mutableListOf<String>()
        val request = SettingsReturnRequest(7, { events += "dispose" }, { events += "return" })
        request.resumed(7)
        assertEquals(emptyList(), events)
        request.pausedOrigin()
        request.resumed(7)
        request.returned()
        assertEquals(listOf("dispose", "return"), events)
    }

    @Test
    fun resultCanCompleteWhenMultiWindowDoesNotPauseTheOrigin() {
        val events = mutableListOf<String>()
        val request = SettingsReturnRequest(7, { events += "dispose" }, { events += "return" })
        request.returned()
        request.resumed(7)
        request.cancel()
        assertEquals(listOf("dispose", "return"), events)
    }

    @Test
    fun newTaskResultDoesNotFinishBeforeTheHostReturns() {
        val events = mutableListOf<String>()
        val request = SettingsReturnRequest(7, { events += "dispose" }, { events += "return" }, acceptsResult = false)
        request.returned()
        request.pausedOrigin()
        request.returned()
        assertEquals(emptyList(), events)
        request.resumed(7)
        assertEquals(listOf("dispose", "return"), events)
    }

    @Test
    fun anOriginThatNeverLeftReturnsWhenTheLeaveWaitEnds() {
        val events = mutableListOf<String>()
        val request = SettingsReturnRequest(7, { events += "dispose" }, { events += "return" }, acceptsResult = false)
        request.leaveTimedOut()
        assertEquals(listOf("dispose", "return"), events)
        request.pausedOrigin()
        request.resumed(7)
        request.leaveTimedOut()
        assertEquals(listOf("dispose", "return"), events)
    }

    @Test
    fun anOriginThatLeftKeepsWaitingForItsReturnPastTheLeaveWait() {
        val events = mutableListOf<String>()
        val request = SettingsReturnRequest(7, { events += "dispose" }, { events += "return" }, acceptsResult = false)
        request.pausedOrigin()
        request.leaveTimedOut()
        assertEquals(emptyList(), events)
        request.resumed(7)
        assertEquals(listOf("dispose", "return"), events)
    }

    @Test
    fun cancellationRemovesListenersAndIgnoresLateResults() {
        val events = mutableListOf<String>()
        val request = SettingsReturnRequest(7, { events += "dispose" }, { events += "return" })
        request.pausedOrigin()
        request.cancel()
        request.resumed(7)
        request.returned()
        request.cancel()
        assertEquals(listOf("dispose"), events)
    }
}

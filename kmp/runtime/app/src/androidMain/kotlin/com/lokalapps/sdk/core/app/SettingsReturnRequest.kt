package com.lokalapps.sdk.core.app

internal class SettingsReturnRequest(
    private val taskId: Int,
    private val dispose: () -> Unit,
    private val onReturn: () -> Unit,
    private val acceptsResult: Boolean = true,
) {
    private var left = false
    private var finished = false

    internal fun pausedOrigin() { left = true }
    internal fun resumed(taskId: Int) { if (left && taskId == this.taskId) complete() }
    internal fun returned() { if (acceptsResult) complete() }

    /**
     * The wait for the origin to leave is over. Without an activity result to wait for, an origin that never left
     * (split screen, a pop-up window) would never be resumed again, so the request completes now rather than never.
     */
    internal fun leaveTimedOut() { if (!left) complete() }

    private fun complete() {
        if (finished) return
        finished = true
        dispose()
        onReturn()
    }
    internal fun cancel() {
        if (finished) return
        finished = true
        dispose()
    }
}

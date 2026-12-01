package com.lokalapps.sdk.core.permissions

/**
 * The permission prompt waiting for the user's answer, if any. Each prompt has its own ID, so a late report from an
 * older prompt's screen can't finish or clear a newer one. Main thread only.
 */
internal class PromptSlot {
    private var lastId = 0
    private var waiting: Pair<Int, () -> Unit>? = null

    /** Opens a new prompt, whose [done] runs once it's answered. One still waiting is done now, so nothing waits forever. */
    fun open(done: () -> Unit): Int {
        val replaced = waiting
        val id = ++lastId
        waiting = id to done
        replaced?.second?.invoke()
        return id
    }

    /** Prompt [id] was answered, if it's still the one waiting. */
    fun done(id: Int) {
        val prompt = waiting?.takeIf { it.first == id } ?: return
        // Cleared first: done can ask again at once, and that request opens a new prompt.
        waiting = null
        prompt.second()
    }

    /** Forgets prompt [id] without finishing it, if it's still the one waiting. */
    fun abandon(id: Int) {
        if (waiting?.first == id) waiting = null
    }
}

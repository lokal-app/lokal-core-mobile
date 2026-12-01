package com.lokalapps.sdk.core.app

/**
 * The started Activities, newest last. In split screen or a pop-up window several are visible at once, so when the
 * newest stops, the one before it is still on screen. Each goes when it stops, so a stopped screen is never kept.
 * By identity, not `equals`. Reads may come from SDK threads.
 */
internal class VisibleActivities<T : Any> {
    private val visible = mutableListOf<T>()

    val current: T? get() = synchronized(visible) { visible.lastOrNull() }

    fun shown(activity: T) = synchronized(visible) {
        visible.removeAll { it === activity }
        visible.add(activity)
        Unit
    }

    fun hidden(activity: T) = synchronized(visible) {
        visible.removeAll { it === activity }
        Unit
    }
}

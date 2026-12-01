package com.lokalapps.sdk.core.app

/**
 * Passes on each intent that opens or reaches the app's screens, once. A new intent can reach two hooks, AndroidX's
 * and a framework's such as Expo's, one after the other, so a repeat of the last one is skipped, by identity.
 * Main thread.
 */
internal class ArrivingIntents<T : Any>(private val pass: (T) -> Unit) {
    private var last: T? = null

    /** A screen was created with [intent]. [restored]: from saved state or from recents, so it was passed on then. */
    fun created(intent: T?, restored: Boolean) {
        if (!restored) arrived(intent)
    }

    /** A new intent reached a screen that's already open. */
    fun arrived(intent: T?) {
        if (intent == null || intent === last) return
        last = intent
        pass(intent)
    }
}

package com.lokalapps.sdk.core.app

/**
 * The phone's screen lock. An Android app can be shown over the lock screen, so before it shows something private it
 * asks whether the phone is locked, and asks the user to unlock it. An iOS app is never shown over the lock screen.
 */
expect object DeviceLock {
    /**
     * Whether the phone is locked now. On Android, a phone with no screen lock is never locked. Always false on iOS.
     */
    fun isLocked(): Boolean

    /**
     * Asks the system to unlock the phone, and gives true once it's unlocked. Android shows its own unlock screen over
     * the app's visible Activity; with a lock that needs no PIN, pattern or password, such as swipe, it unlocks at
     * once. True at once, with nothing shown, when the phone isn't locked, and always on iOS.
     *
     * False when the user backs out or the system can't unlock. Also false, with nothing shown, when the app has no
     * visible Activity to show the unlock screen over, and on Android 7 (API 24 and 25), which can't be asked.
     * Cancelling the caller's coroutine ends the wait; the unlock screen stays until the user is done with it.
     */
    suspend fun requestUnlock(): Boolean
}

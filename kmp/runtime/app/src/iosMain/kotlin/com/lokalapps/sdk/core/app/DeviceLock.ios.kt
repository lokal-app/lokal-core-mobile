package com.lokalapps.sdk.core.app

/** An iOS app is never shown over the lock screen: while it's on screen, the phone is unlocked. */
actual object DeviceLock {
    actual fun isLocked(): Boolean = false

    actual suspend fun requestUnlock(): Boolean = true
}

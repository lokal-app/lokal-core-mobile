package com.lokalapps.sdk.core.app

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import com.lokalapps.sdk.core.logging.Log
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Android's screen lock, through `KeyguardManager`. */
actual object DeviceLock {
    actual fun isLocked(): Boolean = keyguard()?.isKeyguardLocked ?: false

    actual suspend fun requestUnlock(): Boolean {
        val keyguard = keyguard()
        // The system reports an error when asked to unlock a phone that isn't locked, so that case is answered here.
        if (keyguard == null || !keyguard.isKeyguardLocked) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Log.w { "The phone is locked, and Android ${Build.VERSION.RELEASE} can't be asked to unlock it" }
            return false
        }
        val over = HostApp.currentActivity
        if (over == null) {
            Log.w { "The phone is locked, and the app has no visible Activity to show the unlock screen over" }
            return false
        }
        return suspendCancellableCoroutine { answer ->
            // Activity calls belong on the main thread. The system answers there too, and so do Activity events, so
            // everything below runs on that one thread.
            onMainThread {
                var answered = false
                var destroyed: ActivityListener? = null
                fun finish(unlocked: Boolean) {
                    if (answered) return
                    answered = true
                    destroyed?.let(HostApp::removeActivityListener)
                    answer.resume(unlocked)
                }
                // The system doesn't answer once the Activity is destroyed, so its end is an answer too.
                val listener = object : ActivityListener {
                    override fun onDestroyed(activity: Activity) {
                        if (activity === over) finish(!keyguard.isKeyguardLocked)
                    }
                }
                destroyed = listener
                HostApp.addActivityListener(listener)
                // The caller stopped waiting: the unlock screen stays, as the system has no way to take it back, and
                // its answer goes nowhere. Cancellation can come on any thread.
                answer.invokeOnCancellation {
                    onMainThread {
                        answered = true
                        HostApp.removeActivityListener(listener)
                    }
                }
                try {
                    // Destroyed before this ran: the listener above won't hear of it, so it's answered the same way.
                    if (over.isDestroyed) finish(!keyguard.isKeyguardLocked) else dismissKeyguard(keyguard, over, ::finish)
                } catch (e: Exception) {
                    Log.unexpected("unlock_request_failed", emptyMap(), e) { "Could not ask the system to unlock the phone" }
                    finish(false)
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun dismissKeyguard(keyguard: KeyguardManager, activity: Activity, answer: (Boolean) -> Unit) {
        keyguard.requestDismissKeyguard(activity, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = answer(true)
            // The user backed out of the unlock screen.
            override fun onDismissCancelled() = answer(false)
            // The Activity is no longer the visible one, or the phone was unlocked in the meantime.
            override fun onDismissError() = answer(!keyguard.isKeyguardLocked)
        })
    }

    private fun keyguard(): KeyguardManager? =
        HostApp.application?.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager

    private fun onMainThread(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else Handler(Looper.getMainLooper()).post(action)
    }
}

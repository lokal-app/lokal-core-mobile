package com.lokalapps.sdk.core.app

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import java.lang.ref.WeakReference
import java.util.UUID

/** Opens external Settings and reports a return to the launching task. Android only. */
public object SettingsLauncher {
    /**
     * Call on the main thread while [activity] is in front. [onReturn] must recheck the setting; a Settings
     * activity result does not carry its value. The result callback also covers multi-window flows that do not
     * pause the host. A resumed host task covers Activity recreation even when the host discards saved state.
     *
     * Close the returned handle on the main thread to cancel observation. Completion/cancellation removes
     * listeners before invoking consumer code. A process restart requires the consumer to recheck the setting.
     * Activities without an ActivityResultRegistryOwner and NEW_TASK intents use the pause/resume path only. On that
     * path, if [activity] hasn't left within 5 seconds (Settings opened beside it, in split screen or a pop-up window),
     * [onReturn] runs then: nothing else would tell when the user is done.
     */
    public fun open(activity: Activity, intent: Intent, onReturn: () -> Unit): AutoCloseable {
        checkMainThread()
        checkNotNull(HostApp.application) { "HostApp must be initialized before opening Settings" }
        val origin = WeakReference(activity)
        val taskId = activity.taskId
        // NEW_TASK cannot deliver an activity result; Android may immediately return RESULT_CANCELED.
        val acceptsResult = intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK == 0
        var launcher: ActivityResultLauncher<Intent>? = null
        lateinit var listener: ActivityListener
        val handler = Handler(Looper.getMainLooper())
        lateinit var leaveTimeout: Runnable
        val request = SettingsReturnRequest(taskId, dispose = {
            HostApp.removeActivityListener(listener)
            handler.removeCallbacks(leaveTimeout)
            launcher?.unregister()
            launcher = null
        }, onReturn = onReturn, acceptsResult = acceptsResult)
        leaveTimeout = Runnable { request.leaveTimedOut() }
        listener = object : ActivityListener {
            override fun onPaused(activity: Activity) {
                if (activity === origin.get()) request.pausedOrigin()
            }

            override fun onResumed(activity: Activity) { request.resumed(activity.taskId) }

            override fun onDestroyed(activity: Activity) {
                if (activity === origin.get()) {
                    launcher?.unregister()
                    launcher = null
                }
            }
        }
        HostApp.addActivityListener(listener)
        try {
            if (acceptsResult && activity is ActivityResultRegistryOwner) {
                val registered = activity.activityResultRegistry.register(
                    "com.lokalapps.sdk.core.SETTINGS." + UUID.randomUUID(),
                    ActivityResultContracts.StartActivityForResult(),
                ) { request.returned() }
                launcher = registered
                registered.launch(intent)
            } else {
                activity.startActivity(intent)
                // No result will come: only the origin leaving and coming back ends the wait.
                handler.postDelayed(leaveTimeout, LEAVE_TIMEOUT_MS)
            }
        } catch (error: RuntimeException) {
            request.cancel()
            throw error
        }
        return AutoCloseable {
            checkMainThread()
            request.cancel()
        }
    }

    private const val LEAVE_TIMEOUT_MS = 5_000L

    private fun checkMainThread() {
        check(Looper.myLooper() == Looper.getMainLooper()) { "SettingsLauncher must be used on the main thread" }
    }
}

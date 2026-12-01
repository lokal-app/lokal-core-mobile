package com.lokalapps.sdk.core.permissions

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import com.lokalapps.sdk.core.app.HostApp
import com.lokalapps.sdk.core.logging.Log
import java.io.File

/**
 * Android runtime permissions, by name: the state now, and asking the user. [Permissions] is built on it. To ask, it
 * opens a see-through screen over the app's current screen, so the app needn't pass permission results to Core. Main
 * thread only.
 *
 * Android has no "blocked" state to read: after a refusal, the prompt's screen asks whether Android would show the
 * prompt again, and remembers the answer in a file in the app's private storage, one per permission. Each request
 * asks Android again, so the remembered answer corrects itself if the user changes the setting by hand.
 */
internal object RuntimePermissions {
    private val prompts = PromptSlot()

    /** [permission]'s state now, without asking. Null when Core's startup hook didn't run, so there's no app to check. */
    fun state(permission: String): SystemPermissionState? {
        val app = HostApp.application ?: return null
        return when {
            // Allowed, for example in the app's settings: what was known about a refusal no longer holds.
            app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED ->
                SystemPermissionState.GRANTED.also { setBlocked(permission, false) }
            blockedFile(permission)?.exists() == true -> SystemPermissionState.BLOCKED
            else -> SystemPermissionState.CAN_ASK
        }
    }

    /**
     * Asks the user for [permission], then calls [answered] with its state. Answers at once when it's granted, or when
     * the app has no screen in front: Android only asks from a screen the user can see. BLOCKED is asked too: Android
     * answers at once without a prompt, which refreshes what's known. A new request while a prompt shows takes its
     * place, and the older one is answered then. Main thread only.
     */
    fun request(permission: String, answered: (SystemPermissionState?) -> Unit) {
        if (state(permission) == SystemPermissionState.GRANTED) return answered(SystemPermissionState.GRANTED)
        val activity = HostApp.currentActivity ?: return answered(state(permission)).also {
            Log.w { "Can't ask for $permission: the app has no screen in front" }
        }
        val id = prompts.open { answered(state(permission)) }
        try {
            // The screen reports back with this prompt's ID, so a late report from an older screen is ignored.
            activity.startActivity(
                Intent(activity, PermissionActivity::class.java).putExtra(PermissionActivity.PERMISSION, permission).putExtra(PermissionActivity.PROMPT_ID, id),
            )
        } catch (e: Exception) {
            Log.nonFatal(e, mapOf("event" to "permission_prompt_failed", "permission" to permission)) { "Can't open the prompt for $permission" }
            prompts.abandon(id)
            answered(state(permission))
        }
    }

    /**
     * Called by [PermissionActivity] for prompt [id] when it's done, whatever the user chose. [askableBefore] and
     * [askableAfter]: whether Android would show its prompt again after a refusal (`shouldShowRequestPermissionRationale`),
     * before and after this prompt; null when not known. Android also says "not askable" before any refusal, and after a
     * first prompt closed without an answer, so only a change from askable to not askable means the user refused for good.
     */
    internal fun answered(id: Int, permission: String, askableBefore: Boolean?, askableAfter: Boolean?) {
        val granted = state(permission) == SystemPermissionState.GRANTED
        when {
            granted || askableAfter == true -> setBlocked(permission, false)
            askableBefore == true && askableAfter == false -> setBlocked(permission, true)
            // Not askable before or after: a first prompt closed without an answer, or already blocked. Keep what we knew.
        }
        prompts.done(id)
    }

    /**
     * Whether the user refused for good, as the prompt's screen last found: an empty file that exists while it's true.
     * Survives app restarts. It's kept out of backups, which would carry it to a new phone without the refusal:
     * Android doesn't move permissions, so the new phone can still ask.
     */
    private fun setBlocked(permission: String, blocked: Boolean) {
        val file = blockedFile(permission) ?: return
        try {
            if (blocked) file.createNewFile() else file.delete()
        } catch (e: Exception) {
            Log.nonFatal(e, mapOf("event" to "permission_blocked_not_saved", "permission" to permission, "blocked" to blocked.toString())) {
                "Can't save whether $permission is blocked: blocked=$blocked"
            }
        }
    }

    private fun blockedFile(permission: String) =
        HostApp.application?.let { File(it.noBackupFilesDir, "com.lokalapps.sdk.core.permission_blocked.$permission") }
}

/**
 * A see-through screen that only shows the system's permission prompt, then closes. The app's own screen stays
 * visible behind it, and the app stays in the foreground.
 */
internal class PermissionActivity : Activity() {
    /** Whether Android would show its prompt again after a refusal, as it was before this prompt. */
    private var askableBefore: Boolean? = null

    /** The permission and the request that opened this screen. The intent keeps them when the screen is recreated. */
    private val permission get() = intent.getStringExtra(PERMISSION).orEmpty()
    private val promptId get() = intent.getIntExtra(PROMPT_ID, 0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // When recreated, the prompt is already showing; its answer still comes here.
        if (savedInstanceState == null) {
            askableBefore = shouldShowRequestPermissionRationale(permission)
            requestPermissions(arrayOf(permission), REQUEST_CODE)
        } else if (savedInstanceState.containsKey(ASKABLE_BEFORE)) {
            askableBefore = savedInstanceState.getBoolean(ASKABLE_BEFORE)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        askableBefore?.let { outState.putBoolean(ASKABLE_BEFORE, it) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        RuntimePermissions.answered(promptId, permission, askableBefore, askableAfter = shouldShowRequestPermissionRationale(permission))
        finish()
    }

    // Closed without an answer, for example by the system: report the current state. That includes a screen the system
    // destroyed in the background without finishing it, which may never be recreated: waiting for it would hold every
    // later request. If it is recreated, its late answer is ignored for the prompt. Only a configuration change, which
    // recreates it at once, keeps waiting. After an answer this does nothing, even if a newer prompt is already waiting.
    override fun onDestroy() {
        super.onDestroy()
        if (!isChangingConfigurations) RuntimePermissions.answered(promptId, permission, askableBefore = null, askableAfter = null)
    }

    internal companion object {
        const val PERMISSION = "com.lokalapps.sdk.core.permission"
        const val PROMPT_ID = "com.lokalapps.sdk.core.promptId"
        private const val ASKABLE_BEFORE = "askableBefore"
        private const val REQUEST_CODE = 0x10CA
    }
}

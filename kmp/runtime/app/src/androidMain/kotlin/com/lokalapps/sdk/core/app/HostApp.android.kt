package com.lokalapps.sdk.core.app

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.OnNewIntentProvider
import com.lokalapps.sdk.core.logging.Log
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Android's view of the app, kept up to date by Activity callbacks from app start.
 * [HostAppInitializer] installs it before the app's own code runs.
 */
actual object HostApp {
    @Volatile private var installed: Application? = null
    private val visible = VisibleActivities<Activity>()

    /** The app's `Application`, from app start for the whole process. Null only before Core starts. */
    val application: Application? get() = installed

    /**
     * A screen the user can see right now, or null when the app is in the background.
     * The most recently started or resumed Activity that hasn't stopped. When it stops, another one still on
     * screen (split screen, a pop-up window) takes its place. A see-through screen on top doesn't stop the one
     * behind it. Dropped when it stops, so a stopped screen is never kept in memory.
     */
    val currentActivity: Activity? get() = visible.current

    /**
     * The app manifest's `<meta-data>` [key] under `<application>`, as text, such as an SDK's deep link. Null when it's
     * missing or isn't text, or before Core starts. A manifest can't change while the app runs, so read it once.
     */
    fun manifestValue(key: String): String? {
        val app = installed ?: return null
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.packageManager.getApplicationInfo(app.packageName, PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
            } else {
                @Suppress("DEPRECATION")
                app.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_META_DATA)
            }
            info.metaData?.getString(key)
        } catch (e: Exception) {
            Log.unexpected("manifest_unreadable", mapOf("key" to key), e) { "Could not read $key from the app's manifest" }
            null
        }
    }

    private val pendingActions = ArrayDeque<(Activity) -> Unit>()

    /**
     * Runs [action] as soon as the app has a visible Activity: now, when [currentActivity] is set, otherwise once,
     * when the next one starts. Actions queue in call order and each runs at most once. A queued action waits as long
     * as it takes, through any time in the background: it's a queue, not a timeout, so an SDK asking while the app is
     * backgrounded gets its screen when the user comes back. Main thread, like the Activity callbacks that run it.
     */
    fun whenActivityVisible(action: (Activity) -> Unit) {
        val activity = currentActivity
        if (activity != null) action(activity) else pendingActions.addLast(action)
    }

    private fun runPendingActions(activity: Activity) {
        while (pendingActions.isNotEmpty()) pendingActions.removeFirst()(activity)
    }

    private val listeners = CopyOnWriteArrayList<ActivityListener>()

    /**
     * Tells [listener] about the app's Activities from now on, so an SDK needn't register its own Android callbacks.
     * Core's one registration, made at app start, passes every event on. Main thread, as Android calls them.
     */
    fun addActivityListener(listener: ActivityListener) { listeners.addIfAbsent(listener) }

    fun removeActivityListener(listener: ActivityListener) { listeners.remove(listener) }

    private val intentListeners = CopyOnWriteArrayList<IntentListener>()
    private val intents = ArrivingIntents<Intent> { intent -> intentListeners.forEach { it.onIntent(intent) } }

    /**
     * Tells [listener] about each intent that opens or reaches the app's screens from now on, once each: a new
     * screen's intent, and each new intent a screen gets. A screen recreated from saved state or opened from recents
     * brings its old intent, so that one isn't passed on again. Register at app start, in an `SdkInitializer`, to
     * hear the intent that started the app. Main thread.
     */
    fun addIntentListener(listener: IntentListener) { intentListeners.addIfAbsent(listener) }

    fun removeIntentListener(listener: IntentListener) { intentListeners.remove(listener) }

    /**
     * A new intent reached one of the app's screens through a framework that takes it before AndroidX's new-intent
     * listener does, such as Expo once React Native has loaded. Core passes it on like the others, once, even if
     * AndroidX's listener sees it too. Only that framework's integration calls this. Main thread.
     */
    fun newIntent(intent: Intent) { intents.arrived(intent) }

    internal fun install(application: Application) {
        if (installed != null) return
        installed = application
        application.registerActivityLifecycleCallbacks(callbacks)
        // Core's logger prints every line only in a debug build. The app's manifest says whether this is one.
        val debuggable = (application.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        Log.setDebugBuild(debuggable)
    }

    private fun shown(activity: Activity) { visible.shown(activity) }

    private fun hidden(activity: Activity) { visible.hidden(activity) }

    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            val intent: Intent? = activity.intent
            val fromRecents = intent != null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
            intents.created(intent, restored = savedInstanceState != null || fromRecents)
            (activity as? OnNewIntentProvider)?.addOnNewIntentListener { intents.arrived(it) }
            listeners.forEach { it.onCreated(activity, savedInstanceState) }
        }
        override fun onActivityStarted(activity: Activity) {
            shown(activity); listeners.forEach { it.onStarted(activity) }; runPendingActions(activity)
        }
        override fun onActivityResumed(activity: Activity) {
            shown(activity); listeners.forEach { it.onResumed(activity) }; runPendingActions(activity)
        }
        override fun onActivityPaused(activity: Activity) = listeners.forEach { it.onPaused(activity) }
        override fun onActivityStopped(activity: Activity) { hidden(activity); listeners.forEach { it.onStopped(activity) } }
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) { hidden(activity); listeners.forEach { it.onDestroyed(activity) } }
    }
}

/** An intent that opened or reached one of the app's screens, from [HostApp.addIntentListener]. Main thread. */
fun interface IntentListener {
    fun onIntent(intent: Intent)
}

/** The app's Activity events, from [HostApp.addActivityListener]. Override only the ones you need. Main thread. */
interface ActivityListener {
    fun onCreated(activity: Activity, savedInstanceState: Bundle?) {}
    fun onStarted(activity: Activity) {}
    fun onResumed(activity: Activity) {}
    fun onPaused(activity: Activity) {}
    fun onStopped(activity: Activity) {}
    fun onDestroyed(activity: Activity) {}
}

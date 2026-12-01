package com.lokalapps.sdk.core.reactnative

import android.content.Context
import android.content.Intent
import com.lokalapps.sdk.core.app.HostApp
import expo.modules.core.interfaces.Package
import expo.modules.core.interfaces.ReactActivityLifecycleListener

/**
 * Passes Expo's new intents to Core. Once React Native has loaded, Expo hands a screen's new intents to its own
 * listeners before AndroidX's new-intent listener sees them, so without this an SDK listening with
 * `HostApp.addIntentListener` would miss them. Core passes each intent on once, whichever way it came.
 */
class LokalCorePackage : Package {
    override fun createReactActivityLifecycleListeners(activityContext: Context): List<ReactActivityLifecycleListener> =
        listOf(newIntents)

    private val newIntents = object : ReactActivityLifecycleListener {
        override fun onNewIntent(intent: Intent): Boolean {
            HostApp.newIntent(intent)
            return false
        }
    }
}

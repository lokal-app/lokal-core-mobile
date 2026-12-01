package com.lokalapps.sdk.core.settings

import android.content.Context
import com.lokalapps.sdk.core.app.HostApp
import com.lokalapps.sdk.core.logging.Log

/**
 * One SharedPreferences file per store, named after it. Before Core's startup hook has run (in a unit test, or an app
 * that removed it), values are kept in memory for this run only, and that's logged once.
 */
internal actual object PlatformSettings {
    private val memory = mutableMapOf<String, MutableMap<String, String>>()
    private var warned = false

    actual fun string(store: String, key: String): String? {
        val app = HostApp.application ?: return synchronized(memory) { inMemory(store)[key] }
        return app.getSharedPreferences(store, Context.MODE_PRIVATE).getString(key, null)
    }

    actual fun setString(store: String, key: String, value: String?) {
        val app = HostApp.application ?: return synchronized(memory) {
            if (value == null) inMemory(store).remove(key) else inMemory(store)[key] = value
        }
        app.getSharedPreferences(store, Context.MODE_PRIVATE).edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }

    private fun inMemory(store: String): MutableMap<String, String> {
        if (!warned) {
            warned = true
            Log.w { "SdkSettings: Core's startup hook hasn't run, so settings are kept in memory for this run only" }
        }
        return memory.getOrPut(store) { mutableMapOf() }
    }
}

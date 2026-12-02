package com.lokalapps.sdk.core.settings

import android.content.Context
import android.content.SharedPreferences
import com.lokalapps.sdk.core.app.HostApp
import com.lokalapps.sdk.core.logging.Log

/**
 * One SharedPreferences file per store ([settingsFile]). Before Core's startup hook has run (in a unit test, or an
 * app that turned App Startup off and didn't start Core itself), values are kept in memory for this run only. That's
 * reported once, as Core's `storage_not_started` non-fatal: in an app it means saved settings are being lost.
 */
internal actual object PlatformSettings {
    private val memory = mutableMapOf<String, MutableMap<String, String>>()
    private var reported = false

    actual fun string(store: String, key: String): String? {
        val saved = saved(store) ?: return synchronized(memory) { inMemory(store)[key] }
        // Read as whatever is there: a value an older build saved as another type mustn't throw.
        return saved.all[key]?.toString()
    }

    actual fun setString(store: String, key: String, value: String?) {
        val saved = saved(store) ?: return synchronized(memory) {
            if (value == null) inMemory(store).remove(key) else inMemory(store)[key] = value
        }
        saved.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }

    actual fun keys(store: String): Set<String> {
        val saved = saved(store) ?: return synchronized(memory) { inMemory(store).keys.toSet() }
        return saved.all.keys.toSet()
    }

    actual fun clear(store: String) {
        val saved = saved(store) ?: return synchronized(memory) { inMemory(store).clear() }
        saved.edit().clear().apply()
    }

    private fun saved(store: String): SharedPreferences? =
        HostApp.application?.getSharedPreferences(settingsFile(store), Context.MODE_PRIVATE)

    private fun inMemory(store: String): MutableMap<String, String> {
        if (!reported) {
            reported = true
            Log.unexpected(NOT_STARTED_EVENT, mapOf("store" to store)) {
                "SdkSettings: Core's startup hook hasn't run, so settings are kept in memory for this run only"
            }
        }
        return memory.getOrPut(store) { mutableMapOf() }
    }
}

internal const val NOT_STARTED_EVENT = "storage_not_started"

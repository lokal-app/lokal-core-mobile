package com.lokalapps.sdk.core.settings

import platform.Foundation.NSUserDefaults

/** The app's standard UserDefaults, with an unambiguous namespace for each store and key. */
internal actual object PlatformSettings {
    private val defaults get() = NSUserDefaults.standardUserDefaults

    actual fun string(store: String, key: String): String? = defaults.stringForKey(settingsKey(store, key))

    actual fun setString(store: String, key: String, value: String?) {
        val storageKey = settingsKey(store, key)
        if (value == null) defaults.removeObjectForKey(storageKey) else defaults.setObject(value, storageKey)
    }
}

internal fun settingsKey(store: String, key: String): String =
    "com.lokalapps.sdk.core.settings.v2:${store.length}:$store:${key.length}:$key"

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

/**
 * The UserDefaults key of [key] in [store]. Each part has its length before it, so no store and key can add up to
 * another pair's: with a plain `<store>.<key>`, a dotted key in one store reached another store's key.
 *
 * Never change the prefix or the layout: values saved under the old keys would be lost. A new layout gets a prefix of
 * its own, such as `com.lokalapps.sdk.core.settings.v2:`, which no key of this one starts with.
 */
internal fun settingsKey(store: String, key: String): String =
    "com.lokalapps.sdk.core.settings:${store.length}:$store:${key.length}:$key"

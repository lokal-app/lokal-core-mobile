package com.lokalapps.sdk.core.settings

import platform.Foundation.NSUserDefaults

/**
 * One UserDefaults suite per store ([settingsFile]), as Android has one file: an SDK's values are a file of their
 * own, apart from the app's standard defaults and from other SDKs', and clearing a store removes that file's values.
 */
internal actual object PlatformSettings {
    actual fun string(store: String, key: String): String? = defaults(store).stringForKey(key)

    actual fun setString(store: String, key: String, value: String?) {
        val defaults = defaults(store)
        if (value == null) defaults.removeObjectForKey(key) else defaults.setObject(value, key)
    }

    // The suite's own values only: a suite's other reads also search the global domain.
    actual fun keys(store: String): Set<String> =
        defaults(store).persistentDomainForName(settingsFile(store))?.keys.orEmpty().filterIsInstance<String>().toSet()

    actual fun clear(store: String) = defaults(store).removePersistentDomainForName(settingsFile(store))

    private fun defaults(store: String) = NSUserDefaults(suiteName = settingsFile(store))
}

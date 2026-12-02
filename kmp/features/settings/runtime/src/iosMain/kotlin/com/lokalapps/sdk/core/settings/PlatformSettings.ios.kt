package com.lokalapps.sdk.core.settings

import platform.Foundation.NSUserDefaults

/**
 * One UserDefaults suite per store ([settingsFile]), as Android has one file: an SDK's values are a file of their
 * own, apart from the app's standard defaults and from other SDKs', and clearing a store removes that file's values.
 */
internal actual object PlatformSettings {
    // The suite's own values only: `stringForKey` on a suite also answers from the global domain and from defaults
    // the app registered, so a key the SDK never saved could come back with someone else's value.
    actual fun string(store: String, key: String): String? = own(store)?.get(key) as? String

    actual fun setString(store: String, key: String, value: String?) {
        val defaults = defaults(store)
        if (value == null) defaults.removeObjectForKey(key) else defaults.setObject(value, key)
    }

    actual fun keys(store: String): Set<String> = own(store)?.keys.orEmpty().filterIsInstance<String>().toSet()

    actual fun clear(store: String) = defaults(store).removePersistentDomainForName(settingsFile(store))

    private fun own(store: String): Map<Any?, *>? = defaults(store).persistentDomainForName(settingsFile(store))

    private fun defaults(store: String) = NSUserDefaults(suiteName = settingsFile(store))
}

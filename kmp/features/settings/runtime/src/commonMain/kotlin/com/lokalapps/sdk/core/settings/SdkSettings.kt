@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.lokalapps.sdk.core.settings

/**
 * Small values an SDK keeps across app restarts, such as a setting the user picked. A call that wakes a closed app,
 * for example, can read them before any app code runs. SharedPreferences on Android, UserDefaults on iOS, both
 * included in the device's backups, so a value should make sense on a new phone. Any thread.
 *
 * For SDKs only, and each SDK has its own store without naming it: the producer compiler plugin turns
 * `SdkSettings.string(key)` in an SDK's code into a call with that SDK's ID, as it does for `Log`. All of an SDK's
 * modules share the store, and no SDK reaches another's. Code the plugin doesn't build, such as an app, has no store:
 * a call from it fails, and it keeps its own settings in the platform's storage.
 *
 * A getter gives null when nothing is saved under the key, or when what's saved isn't that type. Every type is saved
 * as text, so a value saved with [setString] as `"true"` reads back with [boolean]. A key is any text but the empty one.
 */
@OptIn(CompilerSettingsApi::class)
object SdkSettings {
    fun string(key: String): String? = notAnSdk()
    /** Saves [value] under [key]; null removes it. */
    fun setString(key: String, value: String?): Unit = notAnSdk()

    fun boolean(key: String): Boolean? = notAnSdk()
    /** Saves [value] under [key]; null removes it. */
    fun setBoolean(key: String, value: Boolean?): Unit = notAnSdk()

    fun int(key: String): Int? = notAnSdk()
    /** Saves [value] under [key]; null removes it. */
    fun setInt(key: String, value: Int?): Unit = notAnSdk()

    fun long(key: String): Long? = notAnSdk()
    /** Saves [value] under [key]; null removes it. */
    fun setLong(key: String, value: Long?): Unit = notAnSdk()

    fun double(key: String): Double? = notAnSdk()
    /** Saves [value] under [key]; null removes it. */
    fun setDouble(key: String, value: Double?): Unit = notAnSdk()

    /** The keys the SDK has a value under. */
    fun keys(): Set<String> = notAnSdk()

    /** Removes everything the SDK saved here, keys an older version of it wrote included. Other SDKs' values stay. */
    fun clear(): Unit = notAnSdk()

    /** The store called [name], such as an SDK's ID. For tools and tests; an SDK's own store needs no name. */
    @SettingsToolingApi
    fun named(name: String): SdkSettingsStore = SdkSettingsStore(name)

    // Public binary entry points for compiled SDKs: the compiler plugin turns each call above into the one below.
    @CompilerSettingsApi fun stringFromSdk(sdkId: String, key: String): String? = SdkSettingsStore(sdkId).string(key)
    @CompilerSettingsApi fun setStringFromSdk(sdkId: String, key: String, value: String?) = SdkSettingsStore(sdkId).setString(key, value)
    @CompilerSettingsApi fun booleanFromSdk(sdkId: String, key: String): Boolean? = SdkSettingsStore(sdkId).boolean(key)
    @CompilerSettingsApi fun setBooleanFromSdk(sdkId: String, key: String, value: Boolean?) = SdkSettingsStore(sdkId).setBoolean(key, value)
    @CompilerSettingsApi fun intFromSdk(sdkId: String, key: String): Int? = SdkSettingsStore(sdkId).int(key)
    @CompilerSettingsApi fun setIntFromSdk(sdkId: String, key: String, value: Int?) = SdkSettingsStore(sdkId).setInt(key, value)
    @CompilerSettingsApi fun longFromSdk(sdkId: String, key: String): Long? = SdkSettingsStore(sdkId).long(key)
    @CompilerSettingsApi fun setLongFromSdk(sdkId: String, key: String, value: Long?) = SdkSettingsStore(sdkId).setLong(key, value)
    @CompilerSettingsApi fun doubleFromSdk(sdkId: String, key: String): Double? = SdkSettingsStore(sdkId).double(key)
    @CompilerSettingsApi fun setDoubleFromSdk(sdkId: String, key: String, value: Double?) = SdkSettingsStore(sdkId).setDouble(key, value)
    @CompilerSettingsApi fun keysFromSdk(sdkId: String): Set<String> = SdkSettingsStore(sdkId).keys()
    @CompilerSettingsApi fun clearFromSdk(sdkId: String) = SdkSettingsStore(sdkId).clear()

    private fun notAnSdk(): Nothing = error(
        "SdkSettings is for SDKs built with Lokal Core's producer plugin, which gives each SDK its own store. " +
            "This call wasn't built by it. An app keeps its own settings in SharedPreferences or UserDefaults.",
    )
}

/** One SDK's saved values. What [SdkSettings] says about types and keys holds here. */
class SdkSettingsStore internal constructor(val name: String) {
    init { requireStoreName(name) }

    fun string(key: String): String? = PlatformSettings.string(name, checked(key))
    /** Saves [value] under [key]; null removes it. */
    fun setString(key: String, value: String?) = PlatformSettings.setString(name, checked(key), value)

    fun boolean(key: String): Boolean? = string(key)?.toBooleanStrictOrNull()
    /** Saves [value] under [key]; null removes it. */
    fun setBoolean(key: String, value: Boolean?) = setString(key, value?.toString())

    fun int(key: String): Int? = string(key)?.toIntOrNull()
    /** Saves [value] under [key]; null removes it. */
    fun setInt(key: String, value: Int?) = setString(key, value?.toString())

    fun long(key: String): Long? = string(key)?.toLongOrNull()
    /** Saves [value] under [key]; null removes it. */
    fun setLong(key: String, value: Long?) = setString(key, value?.toString())

    fun double(key: String): Double? = string(key)?.toDoubleOrNull()
    /** Saves [value] under [key]; null removes it. */
    fun setDouble(key: String, value: Double?) = setString(key, value?.toString())

    /** The keys with a value. */
    fun keys(): Set<String> = PlatformSettings.keys(name)

    /** Removes every value. */
    fun clear() = PlatformSettings.clear(name)

    private fun checked(key: String): String = key.also { require(it.isNotEmpty()) { "A setting needs a key." } }
}

internal val STORE_NAME = Regex("[A-Za-z0-9._-]{1,100}")

/**
 * A store's name is part of a file's name on both platforms, so it's kept to what every file system takes: letters,
 * digits, `.`, `-` and `_`, up to 100 of them. A Maven group, which an SDK's ID is, always fits.
 */
internal fun requireStoreName(name: String) = require(STORE_NAME.matches(name)) {
    "\"$name\" can't name a store: use 1 to 100 letters, digits, '.', '-' or '_'."
}

/**
 * Where [store]'s settings are kept: the name of its SharedPreferences file on Android, and of its UserDefaults
 * suite on iOS. Never change it: an app update would lose what its users saved.
 */
internal fun settingsFile(store: String): String = "lokal.settings.$store"

/** Each platform's storage: [store] keeps one SDK's values apart from the others'. */
internal expect object PlatformSettings {
    fun string(store: String, key: String): String?
    fun setString(store: String, key: String, value: String?)
    fun keys(store: String): Set<String>
    fun clear(store: String)
}

/** Binary entry points for producer tooling. Not intended for application calls. */
@kotlin.native.HidesFromObjC
@RequiresOptIn(level = RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION)
annotation class CompilerSettingsApi

/**
 * Opening a store by its name, which reaches any SDK's values. For tools that have no producer plugin of their own
 * and for tests. An SDK gets its own store from [SdkSettings]' functions and needs no name.
 */
@kotlin.native.HidesFromObjC
@RequiresOptIn(level = RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION)
annotation class SettingsToolingApi

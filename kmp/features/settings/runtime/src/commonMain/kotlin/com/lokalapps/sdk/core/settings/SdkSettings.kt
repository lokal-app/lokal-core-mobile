@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.lokalapps.sdk.core.settings

/**
 * Small values an SDK keeps across app restarts, such as a setting the user picked. A call that wakes a closed app,
 * for example, can read them before any app code runs. SharedPreferences on Android, UserDefaults on iOS. Any thread.
 *
 * Each SDK has its own store, without naming it: the producer compiler plugin turns `SdkSettings.string(key)` in an
 * SDK's code into a call with that SDK's ID, as it does for `Log`. All of an SDK's modules share the store. Code the
 * plugin doesn't build, such as the app or a test, names a store with [named].
 */
@OptIn(CompilerSettingsApi::class)
object SdkSettings {
    /** The value saved under [key], or null. */
    fun string(key: String): String? = stringFromSdk(UNNAMED_STORE, key)

    /** Saves [value] under [key]; null removes it. */
    fun setString(key: String, value: String?) = setStringFromSdk(UNNAMED_STORE, key, value)

    /** The store called [name], such as an SDK's ID. */
    fun named(name: String): SdkSettingsStore = SdkSettingsStore(name)

    // Public binary entry points for compiled SDKs; SDK code calls string and setString.
    @CompilerSettingsApi
    fun stringFromSdk(sdkId: String, key: String): String? = SdkSettingsStore(sdkId).string(key)
    @CompilerSettingsApi
    fun setStringFromSdk(sdkId: String, key: String, value: String?) = SdkSettingsStore(sdkId).setString(key, value)
}

/**
 * The store for code the producer plugin doesn't build, such as the app's own. On Android it's the name of that
 * store's SharedPreferences file. Never change it: values saved under the old name would be lost.
 */
internal const val UNNAMED_STORE = "com.lokalapps.sdk.core.settings"

/** One SDK's saved values. */
class SdkSettingsStore internal constructor(val name: String) {
    init { require(name.isNotBlank()) { "A settings store needs a name." } }

    /** The value saved under [key], or null. */
    fun string(key: String): String? = PlatformSettings.string(name, key)

    /** Saves [value] under [key]; null removes it. */
    fun setString(key: String, value: String?) = PlatformSettings.setString(name, key, value)
}

/** Each platform's storage: [store] keeps one SDK's values apart from the others'. */
internal expect object PlatformSettings {
    fun string(store: String, key: String): String?
    fun setString(store: String, key: String, value: String?)
}

/** Binary entry points for producer tooling. Not intended for application calls. */
@kotlin.native.HidesFromObjC
@RequiresOptIn(level = RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION)
annotation class CompilerSettingsApi

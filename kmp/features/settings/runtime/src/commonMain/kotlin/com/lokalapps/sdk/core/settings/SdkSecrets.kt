@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.lokalapps.sdk.core.settings

/**
 * Secrets an SDK keeps across app restarts, such as a sign-in or pairing token: encrypted, kept on this device only
 * and never in a backup. A key the Android Keystore holds encrypts them on Android; the Keychain keeps them on iOS,
 * readable once the phone has been unlocked after a restart, so a call that wakes a locked phone can read them.
 * Deleting the app removes them on both platforms. Any thread; every function suspends while it reads or writes.
 *
 * Store only what the SDK can get again, by signing in or pairing again: a phone's keystore can lose its key, and the
 * secret is then gone. There's no weaker copy to fall back on. A read says which it was: the value ([Secret.Found]),
 * nothing there ([Secret.NotStored]), or storage that can't be read right now ([Secret.Unavailable]), after which the
 * secret is still saved and a later read may give it.
 *
 * For SDKs only, and each SDK has its own secrets, as with [SdkSettings]: the producer compiler plugin gives these
 * calls the SDK's ID. No SDK reaches another's, and a call from code the plugin didn't build fails. A secret's key is
 * saved as it is, so it mustn't say anything secret itself; only the value is protected.
 */
@OptIn(CompilerSettingsApi::class)
object SdkSecrets {
    /** The secret saved under [key]. */
    suspend fun string(key: String): Secret = notAnSdk()

    /**
     * Saves [value] under [key]; null removes it. False when it wasn't saved, because storage can't be written right
     * now: what was there before stays.
     */
    suspend fun setString(key: String, value: String?): Boolean = notAnSdk()

    /** The keys the SDK has a secret under, also when the secrets themselves can't be read. Empty when storage can't be read at all. */
    suspend fun keys(): Set<String> = notAnSdk()

    /**
     * Removes every secret the SDK saved, such as when its user signs out. It needs no key to decrypt anything, so it
     * works when reads don't. False when storage can't be written right now. Other SDKs' secrets stay.
     */
    suspend fun clear(): Boolean = notAnSdk()

    // Public binary entry points for compiled SDKs: the compiler plugin turns each call above into the one below.
    @CompilerSettingsApi suspend fun stringFromSdk(sdkId: String, key: String): Secret = secrets.read(checkedStore(sdkId), checkedKey(key))
    @CompilerSettingsApi suspend fun setStringFromSdk(sdkId: String, key: String, value: String?): Boolean =
        secrets.write(checkedStore(sdkId), checkedKey(key), value)
    @CompilerSettingsApi suspend fun keysFromSdk(sdkId: String): Set<String> = secrets.keys(checkedStore(sdkId))
    @CompilerSettingsApi suspend fun clearFromSdk(sdkId: String): Boolean = secrets.clear(checkedStore(sdkId))

    /**
     * Keeps secrets in memory from now on, for this run, in place of the phone's keystore: for tests, which have no
     * keystore to use. Call it again for an empty store.
     */
    @SettingsToolingApi
    fun keepInMemory() { secrets = SecretStore(MemoryVault(), secretsDispatcher.limitedParallelism(1)) }

    private fun checkedStore(name: String): String = name.also { requireStoreName(it) }
    private fun checkedKey(key: String): String = key.also { require(it.isNotEmpty()) { "A secret needs a key." } }

    private fun notAnSdk(): Nothing = error(
        "SdkSecrets is for SDKs built with Lokal Core's producer plugin, which gives each SDK its own secrets. " +
            "This call wasn't built by it. An app keeps its own secrets in the Android Keystore or the Keychain.",
    )
}

/** What reading a secret gave. */
sealed class Secret {
    /** The secret. */
    class Found(val value: String) : Secret() {
        // Never the value: a result that ends up in a log line mustn't carry the secret there.
        override fun toString() = "Found(hidden)"
    }

    /** Nothing is saved under the key: it never was, it was removed, or the phone lost it and the SDK gets it again. */
    data object NotStored : Secret()

    /**
     * Storage can't be read right now: the phone hasn't been unlocked since it restarted, or its keystore doesn't
     * answer. What's saved is still there, so ask again later; don't sign the user out over this.
     */
    data object Unavailable : Secret()

    /** The secret when it was [Found], else null. */
    val valueOrNull: String? get() = (this as? Found)?.value
}

/**
 * Where [store]'s secrets are kept: the name of its file in Android's no-backup directory, under `lokal/secrets/`, and
 * its Keychain service on iOS. Never change it: an app update would sign its users out.
 */
internal fun secretsName(store: String): String = "lokal.secrets.$store"

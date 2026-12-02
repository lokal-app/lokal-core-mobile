package com.lokalapps.sdk.core.settings

import com.lokalapps.sdk.core.logging.Log
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One try at a platform's secret storage. */
internal sealed class VaultResult<out T> {
    class Done<T>(val value: T) : VaultResult<T>()

    /** The keystore didn't answer, with its error [code]. Worth another try: nothing was changed. */
    class Busy(val code: String) : VaultResult<Nothing>()

    /** The phone hasn't been unlocked since it restarted. It will be; trying again now won't help. */
    data object Locked : VaultResult<Nothing>()

    /** Android only: Core's startup hook hasn't run, so there's no app to keep files for. */
    data object NotStarted : VaultResult<Nothing>()

    /** A read only: the secret can't be decrypted any more, for the reason in [code], and the vault removed it. */
    class Lost(val code: String) : VaultResult<Nothing>()
}

/** A platform's secret storage. Each function tries once and blocks while it does. */
internal interface SecretVault {
    /** The secret, or null when there's none. */
    fun read(store: String, key: String): VaultResult<String?>
    /** Saves [value]; null removes it. */
    fun write(store: String, key: String, value: String?): VaultResult<Unit>
    fun keys(store: String): VaultResult<Set<String>>
    fun clear(store: String): VaultResult<Unit>
}

/** Each platform's storage: a Keystore key and a file on Android, the Keychain on iOS. */
internal expect fun platformSecretVault(): SecretVault

/** Where the vault's blocking work runs. */
internal expect val secretsDispatcher: CoroutineDispatcher

/** What [SdkSecrets] uses. Tests and [SdkSecrets.keepInMemory] replace it. */
@Volatile internal var secrets: SecretStore = SecretStore(platformSecretVault(), secretsDispatcher)

/**
 * [vault] with what every platform needs around it: off the caller's thread, a busy keystore tried again, and each
 * kind of trouble reported once per run as a non-fatal of its own, so its frequency shows in the app's crash reporter.
 * None of them carries a secret; they name the store, the system's error code and, for a lost secret, its key.
 */
internal class SecretStore(
    private val vault: SecretVault,
    private val dispatcher: CoroutineDispatcher,
    private val pause: suspend (Duration) -> Unit = { delay(it) },
) {
    private val reported = mutableSetOf<String>()
    private val reportedLock = Mutex()

    suspend fun read(store: String, key: String): Secret = when (val result = attempt(store, key) { vault.read(store, key) }) {
        is VaultResult.Done -> result.value?.let { Secret.Found(it) } ?: Secret.NotStored
        is VaultResult.Lost -> Secret.NotStored
        else -> Secret.Unavailable
    }

    suspend fun write(store: String, key: String, value: String?): Boolean =
        attempt(store, key) { vault.write(store, key, value) } is VaultResult.Done

    suspend fun keys(store: String): Set<String> =
        (attempt(store, null) { vault.keys(store) } as? VaultResult.Done)?.value.orEmpty()

    suspend fun clear(store: String): Boolean = attempt(store, null) { vault.clear(store) } is VaultResult.Done

    /** Tries [operation], again after each of [RETRY_WAITS] while the keystore is busy, and reports what happened. */
    private suspend fun <T> attempt(store: String, key: String?, operation: () -> VaultResult<T>): VaultResult<T> = withContext(dispatcher) {
        var result = operation()
        var tries = 1
        var firstCode: String? = null
        while (result is VaultResult.Busy && tries <= RETRY_WAITS.size) {
            firstCode = firstCode ?: result.code
            pause(RETRY_WAITS[tries - 1])
            result = operation()
            tries++
        }
        when (result) {
            is VaultResult.Done -> if (firstCode != null) {
                report(RETRIED_EVENT, mapOf("store" to store, "tries" to tries.toString(), "error" to firstCode)) {
                    "SdkSecrets: the keystore answered on try $tries ($firstCode before that)"
                }
            }
            is VaultResult.Busy -> report(UNAVAILABLE_EVENT, mapOf("store" to store, "tries" to tries.toString(), "error" to result.code)) {
                "SdkSecrets: the keystore didn't answer in $tries tries (${result.code}); $store's secrets can't be read or saved right now"
            }
            VaultResult.Locked -> report(LOCKED_EVENT, mapOf("store" to store)) {
                "SdkSecrets: the phone hasn't been unlocked since it restarted, so $store's secrets can't be read yet"
            }
            VaultResult.NotStarted -> report(NOT_STARTED_EVENT, mapOf("store" to store)) {
                "SdkSecrets: Core's startup hook hasn't run, so $store's secrets can't be read or saved"
            }
            is VaultResult.Lost -> report(LOST_EVENT, mapOf("store" to store, "key" to key.orEmpty(), "error" to result.code)) {
                "SdkSecrets: $store's secret \"$key\" can't be decrypted any more (${result.code}) and was removed; the SDK must get it again"
            }
        }
        result
    }

    /** Once per run for each event: an SDK may read a token often, and every later report would say the same. */
    private suspend fun report(event: String, keys: Map<String, String>, message: () -> String) {
        if (reportedLock.withLock { reported.add(event) }) Log.unexpected(event, keys, message = message) else Log.w(message = message)
    }
}

/** How long to wait before each further try at a busy keystore. */
internal val RETRY_WAITS = listOf(100.milliseconds, 400.milliseconds)

internal const val NOT_STARTED_EVENT = "storage_not_started"
internal const val LOCKED_EVENT = "secrets_locked"
internal const val RETRIED_EVENT = "secrets_retried"
internal const val UNAVAILABLE_EVENT = "secrets_unavailable"
internal const val LOST_EVENT = "secrets_lost"

/** Android only, and reported by its cipher each time it happens: the Keystore's key was replaced. */
internal const val KEY_REPLACED_EVENT = "secrets_key_replaced"

/**
 * Secrets kept in memory, for tests. It has no lock of its own: [SdkSecrets.keepInMemory] runs it one call at a time,
 * where the platforms' vaults lock themselves.
 */
internal class MemoryVault : SecretVault {
    private val stores = mutableMapOf<String, MutableMap<String, String>>()

    override fun read(store: String, key: String): VaultResult<String?> = VaultResult.Done(stores[store]?.get(key))

    override fun write(store: String, key: String, value: String?): VaultResult<Unit> {
        val values = stores.getOrPut(store) { mutableMapOf() }
        if (value == null) values.remove(key) else values[key] = value
        return VaultResult.Done(Unit)
    }

    override fun keys(store: String): VaultResult<Set<String>> = VaultResult.Done(stores[store]?.keys.orEmpty().toSet())

    override fun clear(store: String): VaultResult<Unit> {
        stores.remove(store)
        return VaultResult.Done(Unit)
    }
}

package com.lokalapps.sdk.core.settings

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import com.lokalapps.sdk.core.app.HostApp
import com.lokalapps.sdk.core.logging.Log
import java.io.File
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual fun platformSecretVault(): SecretVault =
    FileSecretVault(directory = { HostApp.application?.noBackupFilesDir?.resolve(SECRETS_DIRECTORY) }, cipher = KeystoreCipher())

internal actual val secretsDispatcher: CoroutineDispatcher = Dispatchers.IO

/** Under the app's no-backup directory, which Android never copies to a backup or to another phone. */
internal const val SECRETS_DIRECTORY = "lokal/secrets"

/** Encrypts and decrypts one secret. [context] says whose it is, so a value moved to another key or store won't decrypt. */
internal interface SecretCipher {
    fun encrypt(context: ByteArray, plain: ByteArray): CipherResult
    fun decrypt(context: ByteArray, sealed: ByteArray): CipherResult
}

internal sealed class CipherResult {
    class Bytes(val bytes: ByteArray) : CipherResult()
    /** The keystore didn't answer, with its error [code]: worth another try. */
    class Busy(val code: String) : CipherResult()
    /** Decrypting only: the key is gone or isn't the one that encrypted this, so no try will ever read it. */
    class Lost(val code: String) : CipherResult()
}

/**
 * One file per store, named [secretsName], in [directory]: a line for each secret, its key and its encrypted value, both
 * in Base64. Keys are readable, so the keys can be listed and the file cleared when nothing can be decrypted. A file
 * is replaced whole, through a temporary file, so a crash midway leaves the old one.
 *
 * [directory] is null until Core has started. One vault serves every store, and one call runs at a time.
 */
@OptIn(ExperimentalEncodingApi::class)
internal class FileSecretVault(private val directory: () -> File?, private val cipher: SecretCipher) : SecretVault {
    override fun read(store: String, key: String): VaultResult<String?> = locked {
        val file = file(store) ?: return@locked VaultResult.NotStarted
        val entries = entries(file)
        val sealed = entries[key] ?: return@locked VaultResult.Done(null)
        when (val result = cipher.decrypt(context(store, key), sealed)) {
            is CipherResult.Bytes -> VaultResult.Done(result.bytes.decodeToString())
            is CipherResult.Busy -> VaultResult.Busy(result.code)
            is CipherResult.Lost -> {
                // Lost whether or not its entry could be removed: a failed removal mustn't make the answer "try
                // again", for a secret no try will read. The entry stays, and the next read removes it.
                try {
                    save(file, entries - key)
                } catch (_: java.io.IOException) {
                }
                VaultResult.Lost(result.code)
            }
        }
    }

    override fun write(store: String, key: String, value: String?): VaultResult<Unit> = locked {
        val file = file(store) ?: return@locked VaultResult.NotStarted
        val entries = entries(file)
        if (value == null) {
            if (key in entries) save(file, entries - key)
            return@locked VaultResult.Done(Unit)
        }
        when (val result = cipher.encrypt(context(store, key), value.encodeToByteArray())) {
            is CipherResult.Bytes -> {
                save(file, entries + (key to result.bytes))
                VaultResult.Done(Unit)
            }
            is CipherResult.Busy -> VaultResult.Busy(result.code)
            is CipherResult.Lost -> VaultResult.Busy(result.code)
        }
    }

    override fun keys(store: String): VaultResult<Set<String>> = locked {
        val file = file(store) ?: return@locked VaultResult.NotStarted
        VaultResult.Done(entries(file).keys)
    }

    override fun clear(store: String): VaultResult<Unit> = locked {
        val file = file(store) ?: return@locked VaultResult.NotStarted
        remove(file)
        VaultResult.Done(Unit)
    }

    /** A file that can't be read or written is the phone's storage failing: as with a busy keystore, worth another try. */
    private fun <T> locked(block: () -> VaultResult<T>): VaultResult<T> = synchronized(this) {
        try {
            block()
        } catch (e: java.io.IOException) {
            VaultResult.Busy("file:${e::class.java.simpleName}")
        }
    }

    private fun file(store: String): File? = directory()?.resolve(secretsName(store))

    private fun context(store: String, key: String): ByteArray = "$store\u0000$key".encodeToByteArray()

    /** The file's entries. A line that isn't an entry is skipped: it can't be a secret anyone can read. */
    private fun entries(file: File): Map<String, ByteArray> {
        if (!file.isFile) return emptyMap()
        return file.readLines().mapNotNull { line ->
            val parts = line.split(' ')
            if (parts.size != 2) return@mapNotNull null
            runCatching { Base64.decode(parts[0]).decodeToString() to Base64.decode(parts[1]) }.getOrNull()
        }.toMap()
    }

    /**
     * Removes [file]. `File.delete` says false and throws nothing when it couldn't, and a secret that is still there
     * mustn't be reported as removed, so that's a failure here. A file that's already gone is fine.
     */
    private fun remove(file: File) {
        if (!file.delete() && file.exists()) throw java.io.IOException("can't delete $file")
    }

    private fun save(file: File, entries: Map<String, ByteArray>) {
        if (entries.isEmpty()) {
            remove(file)
            return
        }
        val parent = file.parentFile ?: throw java.io.IOException("no directory for $file")
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) throw java.io.IOException("can't create $parent")
        val temporary = File(parent, file.name + ".new")
        temporary.writeText(entries.entries.joinToString("") { (key, sealed) ->
            Base64.encode(key.encodeToByteArray()) + " " + Base64.encode(sealed) + "\n"
        })
        if (!temporary.renameTo(file)) {
            temporary.delete()
            throw java.io.IOException("can't replace $file")
        }
    }
}

/**
 * How often [SecretStore] tries one read or save: once, and again after each of [RETRY_WAITS]. A number of its own, and
 * not worked out from that list, because the first use of either makes this file's cipher: the list isn't there yet.
 */
internal const val TRIES_OF_ONE_OPERATION = 3

/** Why a key that's there couldn't be loaded. */
internal enum class Unloadable {
    /** The Keystore says a later try may work. */
    Passing,
    /** The Keystore says no try will. */
    Gone,
    /** It doesn't say. */
    Unknown,
}

/**
 * Decides when a key that won't load is gone for good, which is when its secrets count as lost and a save replaces it.
 * Where the Keystore says, that's the answer. Where it doesn't, one failure may be the Keystore out of reach for a
 * moment, so the key is gone only once it has failed [limit] times in a row with no load working in between: every
 * try of one read or save, which [SecretStore] spreads over half a second. Until then the answer is "try again".
 *
 * Not safe for use from two threads at once: [FileSecretVault] runs one call at a time.
 */
internal class UnloadableKey(private val limit: Int = TRIES_OF_ONE_OPERATION) {
    private var failures = 0

    /** The key loaded, or there's none. */
    fun loaded() { failures = 0 }

    /** Whether the key is gone for good, after a failure of this [kind]. */
    fun isGone(kind: Unloadable): Boolean = when (kind) {
        Unloadable.Passing -> false
        Unloadable.Gone -> true
        Unloadable.Unknown -> ++failures >= limit
    }
}

/**
 * AES-GCM with a key the Android Keystore makes and keeps, so the file's values can't be read anywhere else. The key
 * may be hardware-backed: that depends on the phone and on whether its secure hardware supports this kind of key.
 * This doesn't check, so a phone whose Keystore keeps the key in software works too. The key isn't tied to the lock
 * screen or to biometrics, which would make Android throw it away when the user changes either, and it isn't in
 * StrongBox, which fails on some phones.
 *
 * A key that's there and won't load is the hard case: the Keystore may only be out of reach for a moment, or the key
 * may be gone for good, and removing a key loses every secret it encrypted. [UnloadableKey] decides which it is.
 *
 * A sealed value is the 12-byte nonce the Keystore picked, then the ciphertext and its tag.
 */
internal class KeystoreCipher(private val alias: String = "lokal.secrets") : SecretCipher {
    private val unloadable = UnloadableKey()

    override fun encrypt(context: ByteArray, plain: ByteArray): CipherResult {
        return try {
            val existing = try {
                key()
            } catch (e: UnrecoverableKeyException) {
                if (!unloadable.isGone(kind(e))) return CipherResult.Busy(code(e))
                // The key is there and can't be used, now or later: reads answer that its secrets are lost. Without a
                // new key no secret could be saved again either, so start again.
                removeKey(code(e))
                null
            }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            try {
                cipher.init(Cipher.ENCRYPT_MODE, existing ?: newKey())
            } catch (e: KeyPermanentlyInvalidatedException) {
                // The phone threw the key away. What it encrypted is lost, and each read will find that out; start again.
                removeKey("key_invalidated")
                cipher.init(Cipher.ENCRYPT_MODE, newKey())
            }
            cipher.updateAAD(context)
            CipherResult.Bytes(cipher.iv + cipher.doFinal(plain))
        } catch (e: Exception) {
            CipherResult.Busy(code(e))
        }
    }

    override fun decrypt(context: ByteArray, sealed: ByteArray): CipherResult {
        if (sealed.size <= NONCE_BYTES) return CipherResult.Lost("malformed")
        return try {
            val key = key() ?: return CipherResult.Lost("key_missing")
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES))
            cipher.updateAAD(context)
            CipherResult.Bytes(cipher.doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES))
        } catch (e: AEADBadTagException) {
            CipherResult.Lost("bad_tag")
        } catch (e: KeyPermanentlyInvalidatedException) {
            CipherResult.Lost("key_invalidated")
        } catch (e: UnrecoverableKeyException) {
            if (unloadable.isGone(kind(e))) CipherResult.Lost("key_unrecoverable") else CipherResult.Busy(code(e))
        } catch (e: Exception) {
            CipherResult.Busy(code(e))
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun key(): SecretKey? = (keyStore().getKey(alias, null) as? SecretKey).also { unloadable.loaded() }

    /** Removes the key, for a new one to be made, and says so: every secret it encrypted, of every SDK, is lost with it. */
    private fun removeKey(error: String) {
        keyStore().deleteEntry(alias)
        Log.unexpected(KEY_REPLACED_EVENT, mapOf("error" to error)) {
            "SdkSecrets: the Keystore's key can't be used any more ($error) and was replaced; " +
                "the secrets every SDK saved on this phone are lost, and each SDK must get its own again"
        }
    }

    private fun newKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }

    /**
     * What a key that couldn't be loaded means. Android says from 13 on, in the Keystore's own error under [e], whether
     * a later try may work. Before that it doesn't say.
     */
    private fun kind(e: UnrecoverableKeyException): Unloadable {
        val cause = e.cause
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || cause !is android.security.KeyStoreException) return Unloadable.Unknown
        return if (cause.isTransientFailure) Unloadable.Passing else Unloadable.Gone
    }

    /** The error as the non-fatal's `error`: the exception's class, and its cause's, where the Keystore's own code is. */
    private fun code(e: Exception): String = listOfNotNull(e::class.java.simpleName, e.cause?.let { it::class.java.simpleName }).joinToString("/")

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
    }
}

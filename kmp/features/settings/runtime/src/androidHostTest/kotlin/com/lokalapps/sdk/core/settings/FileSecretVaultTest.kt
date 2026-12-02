package com.lokalapps.sdk.core.settings

import java.io.File
import java.nio.file.Files
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The file half of Android's secrets, with real AES-GCM under a key made here: these tests run on the computer, which
 * has no Android Keystore. What the Keystore itself does ([KeystoreCipher]) needs a phone or an emulator.
 */
class FileSecretVaultTest {
    private val directory: File = Files.createTempDirectory("secrets").toFile()
    private val cipher = SoftwareCipher()
    private val vault = FileSecretVault({ directory }, cipher)
    private val calling = "com.example.callingsdk"
    private val payment = "com.example.paymentsdk"

    /** AES-GCM as [KeystoreCipher] does it, laid out the same: the nonce, then the ciphertext and its tag. */
    private class SoftwareCipher : SecretCipher {
        var key: SecretKey = newKey()
        var busy: String? = null
        fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        override fun encrypt(context: ByteArray, plain: ByteArray): CipherResult {
            busy?.let { return CipherResult.Busy(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key); updateAAD(context) }
            return CipherResult.Bytes(cipher.iv + cipher.doFinal(plain))
        }

        override fun decrypt(context: ByteArray, sealed: ByteArray): CipherResult {
            busy?.let { return CipherResult.Busy(it) }
            if (sealed.size <= 12) return CipherResult.Lost("malformed")
            return try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12))
                cipher.updateAAD(context)
                CipherResult.Bytes(cipher.doFinal(sealed, 12, sealed.size - 12))
            } catch (e: AEADBadTagException) {
                CipherResult.Lost("bad_tag")
            }
        }
    }

    @AfterTest fun removeFiles() { directory.deleteRecursively() }

    private fun read(store: String, key: String): String? = assertIs<VaultResult.Done<String?>>(vault.read(store, key)).value
    private fun write(store: String, key: String, value: String?) { assertIs<VaultResult.Done<Unit>>(vault.write(store, key, value)) }
    private fun keys(store: String): Set<String> = assertIs<VaultResult.Done<Set<String>>>(vault.keys(store)).value
    private fun file(store: String) = File(directory, "lokal.secrets.$store")

    @Test fun aSecretIsSavedReadReplacedAndRemoved() {
        assertNull(read(calling, "token"))
        write(calling, "token", "first")
        assertEquals("first", read(calling, "token"))
        write(calling, "token", "second ✓ 日本語\nline two")
        assertEquals("second ✓ 日本語\nline two", read(calling, "token"))
        write(calling, "token", null)
        assertNull(read(calling, "token"))
        write(calling, "token", null)
    }

    /**
     * A store's secrets are one file of its published name. An app update that moved it would sign its users out, so a
     * failure here isn't fixed by updating the expected text.
     */
    @Test fun aStoresSecretsAreOneFileOfItsPublishedNameWithNoReadableValue() {
        write(calling, "auth_token", "the-secret-value")
        assertEquals(listOf("lokal.secrets.com.example.callingsdk"), directory.list().orEmpty().toList())
        val saved = file(calling).readText()
        assertFalse("the-secret-value" in saved)
        assertFalse("auth_token" in saved)
        // A fresh vault, as after the app restarts, reads it with the same key.
        assertEquals("the-secret-value", assertIs<VaultResult.Done<String?>>(FileSecretVault({ directory }, cipher).read(calling, "auth_token")).value)
    }

    @Test fun eachStoreHasItsOwnSecretsAndClearingOneLeavesTheOther() {
        write(calling, "token", "calling's")
        write(calling, "odd key: é / 💬", "second")
        write(payment, "token", "payment's")
        assertEquals(setOf("token", "odd key: é / 💬"), keys(calling))
        assertEquals("second", read(calling, "odd key: é / 💬"))
        assertIs<VaultResult.Done<Unit>>(vault.clear(calling))
        assertTrue(keys(calling).isEmpty())
        assertNull(read(calling, "token"))
        assertFalse(file(calling).exists())
        assertEquals("payment's", read(payment, "token"))
        assertIs<VaultResult.Done<Unit>>(vault.clear(calling))
    }

    @Test fun removingTheLastSecretRemovesTheFile() {
        write(calling, "token", "value")
        write(calling, "token", null)
        assertFalse(file(calling).exists())
    }

    @Test fun aSecretWhoseKeyIsGoneIsLostRemovedAndTheOthersListed() {
        write(calling, "token", "value")
        write(calling, "other", "value")
        cipher.key = cipher.newKey()
        assertEquals(setOf("token", "other"), keys(calling))
        assertEquals("bad_tag", assertIs<VaultResult.Lost>(vault.read(calling, "token")).code)
        assertEquals(setOf("other"), keys(calling))
        assertNull(read(calling, "token"))
        // Saving again works with the new key, and clearing never needed one.
        write(calling, "token", "again")
        assertEquals("again", read(calling, "token"))
        assertIs<VaultResult.Done<Unit>>(vault.clear(calling))
    }

    /** A lost secret is lost also when its entry can't be removed: "try again" would be the wrong answer for it. */
    @Test fun aLostSecretIsLostAlsoWhenItsEntryCannotBeRemoved() {
        write(calling, "token", "value")
        write(calling, "other", "value")
        cipher.key = cipher.newKey()
        // A directory where the file's replacement is written first, so the file can't be saved.
        val blocker = File(directory, "lokal.secrets.$calling.new").apply { mkdirs() }
        assertEquals("bad_tag", assertIs<VaultResult.Lost>(vault.read(calling, "token")).code)
        assertEquals(setOf("token", "other"), keys(calling))
        // The next read removes it.
        blocker.deleteRecursively()
        assertIs<VaultResult.Lost>(vault.read(calling, "token"))
        assertEquals(setOf("other"), keys(calling))
    }

    /** A value is tied to its store and key: copied under another key or into another store's file, it doesn't decrypt. */
    @Test fun aSecretMovedToAnotherKeyOrStoreDoesNotDecrypt() {
        write(calling, "token", "value")
        val line = file(calling).readText().trim()
        val sealed = line.substringAfter(' ')
        @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
        val otherKey = kotlin.io.encoding.Base64.encode("other".encodeToByteArray())
        file(calling).writeText("$otherKey $sealed\n")
        assertIs<VaultResult.Lost>(vault.read(calling, "other"))
        file(payment).writeText("$line\n")
        assertIs<VaultResult.Lost>(vault.read(payment, "token"))
    }

    @Test fun aDamagedFileLosesOnlyWhatCannotBeRead() {
        write(calling, "token", "value")
        file(calling).appendText("not an entry\n!!! ???\n")
        assertEquals("value", read(calling, "token"))
        assertEquals(setOf("token"), keys(calling))
        @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
        val key = kotlin.io.encoding.Base64.encode("short".encodeToByteArray())
        file(calling).appendText("$key AAAA\n")
        assertEquals("malformed", assertIs<VaultResult.Lost>(vault.read(calling, "short")).code)
        assertEquals("value", read(calling, "token"))
    }

    @Test fun aBusyKeystoreChangesNothing() {
        write(calling, "token", "value")
        cipher.busy = "KeyStoreException"
        assertEquals("KeyStoreException", assertIs<VaultResult.Busy>(vault.read(calling, "token")).code)
        assertIs<VaultResult.Busy>(vault.write(calling, "token", "new"))
        // Listing, removing and clearing need no key.
        assertEquals(setOf("token"), keys(calling))
        cipher.busy = null
        assertEquals("value", read(calling, "token"))
        cipher.busy = "KeyStoreException"
        write(calling, "token", null)
        assertIs<VaultResult.Done<Unit>>(vault.clear(calling))
    }

    @Test fun beforeCoreHasStartedThereIsNowhereToKeepSecrets() {
        val notStarted = FileSecretVault({ null }, cipher)
        assertEquals(VaultResult.NotStarted, notStarted.read(calling, "token"))
        assertEquals(VaultResult.NotStarted, notStarted.write(calling, "token", "value"))
        assertEquals(VaultResult.NotStarted, notStarted.keys(calling))
        assertEquals(VaultResult.NotStarted, notStarted.clear(calling))
    }

    /** `File.delete` answers false without throwing. A store that's still there mustn't be reported as cleared. */
    @Test fun aStoreThatCannotBeDeletedIsNotReportedCleared() {
        // A directory with something in it, where the store's file would be: it can't be deleted as a file is.
        file(calling).mkdirs()
        File(file(calling), "kept").writeText("x")
        assertEquals("file:IOException", assertIs<VaultResult.Busy>(vault.clear(calling)).code)
        assertTrue(file(calling).exists())
        // One that's already gone is cleared.
        assertIs<VaultResult.Done<Unit>>(vault.clear(payment))
    }

    @Test fun aDirectoryThatCannotBeMadeIsWorthAnotherTry() {
        val blocked = File(directory, "a-file").apply { writeText("x") }
        val vault = FileSecretVault({ File(blocked, "inside") }, cipher)
        assertIs<VaultResult.Busy>(vault.write(calling, "token", "value"))
    }
}

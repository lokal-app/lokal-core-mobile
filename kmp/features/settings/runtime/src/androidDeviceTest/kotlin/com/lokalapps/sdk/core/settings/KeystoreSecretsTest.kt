package com.lokalapps.sdk.core.settings

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lokalapps.sdk.core.app.HostApp
import java.io.File
import java.security.KeyStore
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith

/**
 * The real Android Keystore, on a phone or an emulator: what [FileSecretVaultTest] can't check on the computer.
 * `./gradlew :runtime:core-settings:connectedAndroidDeviceTest`, with one connected.
 */
@RunWith(AndroidJUnit4::class)
@OptIn(CompilerSettingsApi::class)
class KeystoreSecretsTest {
    private val alias = "lokal.secrets.device-test"
    private val context = "com.example.callingsdk\u0000token".encodeToByteArray()
    private val store = "com.example.keystore-test"
    private val directory: File get() = File(InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir, "lokal/secrets-device-test")

    @BeforeTest @AfterTest fun clean() {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
        directory.deleteRecursively()
        runTest { SdkSecrets.clearFromSdk(store) }
    }

    private fun sealed(cipher: SecretCipher, text: String): ByteArray = assertIs<CipherResult.Bytes>(cipher.encrypt(context, text.encodeToByteArray())).bytes
    private fun opened(cipher: SecretCipher, sealed: ByteArray, context: ByteArray = this.context): String =
        assertIs<CipherResult.Bytes>(cipher.decrypt(context, sealed)).bytes.decodeToString()

    @Test fun theKeystoreMakesAKeyOnceAndItOutlivesTheCipher() {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertFalse(keyStore.containsAlias(alias))
        val sealed = sealed(KeystoreCipher(alias), "the-secret ✓ 日本語")
        assertTrue(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias))
        assertFalse("the-secret" in sealed.decodeToString())
        // As after the app restarts: a new cipher finds the same key.
        assertEquals("the-secret ✓ 日本語", opened(KeystoreCipher(alias), sealed))
    }

    @Test fun eachValueGetsItsOwnNonce() {
        val cipher = KeystoreCipher(alias)
        assertFalse(sealed(cipher, "same").contentEquals(sealed(cipher, "same")))
    }

    @Test fun aValueUnderAnotherContextOrDamagedIsLost() {
        val cipher = KeystoreCipher(alias)
        val sealed = sealed(cipher, "value")
        assertEquals("bad_tag", assertIs<CipherResult.Lost>(cipher.decrypt("other\u0000key".encodeToByteArray(), sealed)).code)
        val damaged = sealed.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() }
        assertEquals("bad_tag", assertIs<CipherResult.Lost>(cipher.decrypt(context, damaged)).code)
        assertEquals("malformed", assertIs<CipherResult.Lost>(cipher.decrypt(context, ByteArray(12))).code)
        assertEquals("value", opened(cipher, sealed))
    }

    @Test fun aValueWhoseKeyIsGoneIsLostAndSavingMakesANewKey() {
        val cipher = KeystoreCipher(alias)
        val sealed = sealed(cipher, "value")
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
        assertEquals("key_missing", assertIs<CipherResult.Lost>(cipher.decrypt(context, sealed)).code)
        val again = sealed(cipher, "again")
        assertEquals("again", opened(cipher, again))
        // The old value was sealed with the key that's gone.
        assertEquals("bad_tag", assertIs<CipherResult.Lost>(cipher.decrypt(context, sealed)).code)
    }

    @Test fun theFileVaultKeepsSecretsUnderTheKeystoresKey() {
        val vault = FileSecretVault({ directory }, KeystoreCipher(alias))
        assertIs<VaultResult.Done<Unit>>(vault.write(store, "auth_token", "the-secret-value"))
        assertFalse("the-secret-value" in File(directory, "lokal.secrets.$store").readText())
        val restarted = FileSecretVault({ directory }, KeystoreCipher(alias))
        assertEquals("the-secret-value", assertIs<VaultResult.Done<String?>>(restarted.read(store, "auth_token")).value)
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
        assertIs<VaultResult.Lost>(restarted.read(store, "auth_token"))
        assertNull(assertIs<VaultResult.Done<String?>>(restarted.read(store, "auth_token")).value)
    }

    /** All of it as an SDK's compiled call reaches it: Core started by App Startup, the app's no-backup directory, Core's own key. */
    @Test fun anSdksSecretsAreSavedReadAndClearedInTheApp() = runTest {
        val app = assertNotNull(HostApp.application, "Core's startup hook didn't run in the test's app")
        assertEquals(Secret.NotStored, SdkSecrets.stringFromSdk(store, "token"))
        assertTrue(SdkSecrets.setStringFromSdk(store, "token", "saved"))
        assertEquals("saved", SdkSecrets.stringFromSdk(store, "token").valueOrNull)
        assertEquals(setOf("token"), SdkSecrets.keysFromSdk(store))
        val file = File(app.noBackupFilesDir, "lokal/secrets/lokal.secrets.$store")
        assertTrue(file.isFile)
        assertFalse("saved" in file.readText())
        assertTrue(SdkSecrets.clearFromSdk(store))
        assertFalse(file.exists())
        assertEquals(Secret.NotStored, SdkSecrets.stringFromSdk(store, "token"))
    }

    /** Settings in the app too: a real SharedPreferences file of the published name. */
    @Test fun anSdksSettingsAreAFileOfTheirPublishedName() {
        val app = assertNotNull(HostApp.application)
        SdkSettings.setBooleanFromSdk(store, "start_on_speaker", true)
        SdkSettings.setStringFromSdk(store, "ringtone", "bell")
        assertEquals(true, SdkSettings.booleanFromSdk(store, "start_on_speaker"))
        assertEquals(setOf("start_on_speaker", "ringtone"), SdkSettings.keysFromSdk(store))
        assertEquals("bell", app.getSharedPreferences("lokal.settings.$store", 0).getString("ringtone", null))
        SdkSettings.clearFromSdk(store)
        assertTrue(SdkSettings.keysFromSdk(store).isEmpty())
        assertNull(app.getSharedPreferences("lokal.settings.$store", 0).getString("ringtone", null))
    }
}

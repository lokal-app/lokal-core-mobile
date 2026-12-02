package com.lokalapps.sdk.core.settings

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Security.kSecAttrService

/**
 * The real Keychain. A test program the simulator runs by itself has none (every call gives -25291, "no keychain is
 * available"), so these tests pass without checking anything there. `scripts/test-keychain.sh` runs them for real: it
 * gives the program an app's identifier and runs it as an app on a booted simulator.
 */
@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
class KeychainVaultTest {
    private val calling = "com.example.keychain-test.calling"
    private val payment = "com.example.keychain-test.payment"
    private val marker = NSTemporaryDirectory() + "lokal-keychain-test-" + NSUUID().UUIDString + "/installed"
    private val vault = KeychainVault(installMarker = { marker })

    /** Whether there's a Keychain to test. Says so once when there isn't, so a run that checked nothing shows it. */
    private val available: Boolean by lazy {
        val probe = KeychainVault(installMarker = { null }).keys(calling)
        // Only "no keychain is available" means there's none: any other error is the vault's, and fails the tests.
        (!(probe is VaultResult.Busy && probe.code == "OSStatus -25291")).also { if (!it) println("KeychainVaultTest: no Keychain here; nothing was checked") }
    }

    @AfterTest fun removeItems() {
        if (!available) return
        val plain = KeychainVault(installMarker = { null })
        plain.clear(calling)
        plain.clear(payment)
        NSFileManager.defaultManager.removeItemAtPath(marker.substringBeforeLast('/'), error = null)
    }

    private fun read(vault: KeychainVault, store: String, key: String): String? = done(vault.read(store, key))
    private fun write(vault: KeychainVault, store: String, key: String, value: String?) { done(vault.write(store, key, value)) }
    private fun keys(vault: KeychainVault, store: String): Set<String> = done(vault.keys(store))

    /** The answer, or a failure that says what the Keychain's error was. */
    private fun <T> done(result: VaultResult<T>): T = when (result) {
        is VaultResult.Done -> result.value
        is VaultResult.Busy -> fail("the Keychain answered ${result.code}")
        is VaultResult.Lost -> fail("lost: ${result.code}")
        VaultResult.Locked -> fail("the Keychain is locked")
        VaultResult.NotStarted -> fail("not started")
    }

    @Test fun aSecretIsSavedReadReplacedAndRemoved() {
        if (!available) return
        assertNull(read(vault, calling, "token"))
        write(vault, calling, "token", "first")
        assertEquals("first", read(vault, calling, "token"))
        write(vault, calling, "token", "second ✓ 日本語\nline two")
        assertEquals("second ✓ 日本語\nline two", read(vault, calling, "token"))
        write(vault, calling, "token", null)
        assertNull(read(vault, calling, "token"))
        write(vault, calling, "token", null)
    }

    @Test fun eachStoreHasItsOwnSecretsAndClearingOneLeavesTheOther() {
        if (!available) return
        assertTrue(keys(vault, calling).isEmpty())
        write(vault, calling, "token", "calling's")
        write(vault, calling, "odd key: é / 💬", "second")
        write(vault, payment, "token", "payment's")
        assertEquals(setOf("token", "odd key: é / 💬"), keys(vault, calling))
        assertEquals("second", read(vault, calling, "odd key: é / 💬"))
        done(vault.clear(calling))
        assertTrue(keys(vault, calling).isEmpty())
        assertNull(read(vault, calling, "token"))
        assertEquals("payment's", read(vault, payment, "token"))
        done(vault.clear(calling))
    }

    /**
     * `cku` is the Keychain's name for "after first unlock, this device only": readable while the phone is locked again,
     * so an SDK woken in the background can read its token, and never in a backup or on another device.
     */
    @Test fun aSecretIsReadableAfterFirstUnlockOnThisDeviceOnly() {
        if (!available) return
        write(vault, calling, "token", "value")
        write(vault, calling, "token", "replaced")
        val protection = vault.attributes("pdmn", mapOf(kSecAttrService to "lokal.secrets.$calling"))
        assertEquals(setOf("cku"), done(protection))
    }

    /**
     * Without the marker the next launch would take this launch's secrets for an earlier install's and remove them.
     * So while it can't be written, nothing is saved.
     */
    @Test fun nothingIsSavedUntilTheInstallMarkerCanBeWritten() {
        if (!available) return
        // A file where the marker's directory would be: neither the directory nor the marker can be created.
        val blocked = NSTemporaryDirectory() + "lokal-keychain-test-blocked-" + NSUUID().UUIDString
        assertTrue(NSFileManager.defaultManager.createFileAtPath(blocked, contents = null, attributes = null))
        try {
            val unmarked = KeychainVault(installMarker = { "$blocked/lokal/installed" })
            assertEquals("install_marker", assertIs<VaultResult.Busy>(unmarked.write(calling, "token", "value")).code)
            assertIs<VaultResult.Busy>(unmarked.read(calling, "token"))
            assertNull(read(KeychainVault(installMarker = { null }), calling, "token"))
        } finally {
            NSFileManager.defaultManager.removeItemAtPath(blocked, error = null)
        }
    }

    /** The Keychain keeps an app's items when the app is deleted; the marker file goes with the app. */
    @Test fun secretsOfAnEarlierInstallAreRemovedOnFirstUseAndKeptAfterThat() {
        if (!available) return
        write(vault, calling, "token", "saved")
        write(vault, payment, "token", "saved too")
        assertTrue(NSFileManager.defaultManager.fileExistsAtPath(marker))
        // The app restarts, or is updated: the marker is still there.
        assertEquals("saved", read(KeychainVault(installMarker = { marker }), calling, "token"))
        // The app is deleted and installed again: the marker is gone, the Keychain's items aren't.
        NSFileManager.defaultManager.removeItemAtPath(marker, error = null)
        val reinstalled = KeychainVault(installMarker = { marker })
        assertNull(read(reinstalled, calling, "token"))
        assertNull(read(reinstalled, payment, "token"))
        assertTrue(NSFileManager.defaultManager.fileExistsAtPath(marker))
        write(reinstalled, calling, "token", "new")
        assertEquals("new", read(KeychainVault(installMarker = { marker }), calling, "token"))
    }
}

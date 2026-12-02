package com.lokalapps.sdk.core.settings

import com.lokalapps.sdk.core.logging.Log
import com.lokalapps.sdk.core.logging.LokalLogger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.runTest

@OptIn(CompilerSettingsApi::class, SettingsToolingApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SdkSecretsTest {
    private val calling = "com.example.callingsdk"
    private val payment = "com.example.paymentsdk"

    /** Each non-fatal's event with its details, in order. */
    private val reports = mutableListOf<Map<String, String>>()
    private val warnings = mutableListOf<String>()
    private val waits = mutableListOf<Duration>()
    private var previousLogger: LokalLogger? = null

    /** A vault that gives [answers] in turn, then the last one for good. */
    private class Scripted(vararg answers: VaultResult<String?>) : SecretVault {
        private val answers = answers.toMutableList()
        var calls = 0
        private fun next(): VaultResult<String?> = (if (answers.size > 1) answers.removeAt(0) else answers[0]).also { calls++ }
        override fun read(store: String, key: String): VaultResult<String?> = next()
        override fun write(store: String, key: String, value: String?): VaultResult<Unit> = next().asUnit()
        override fun keys(store: String): VaultResult<Set<String>> = when (val answer = next()) {
            is VaultResult.Done -> VaultResult.Done(setOfNotNull(answer.value))
            is VaultResult.Busy -> answer
            is VaultResult.Lost -> answer
            VaultResult.Locked -> VaultResult.Locked
            VaultResult.NotStarted -> VaultResult.NotStarted
        }
        override fun clear(store: String): VaultResult<Unit> = next().asUnit()
        private fun VaultResult<String?>.asUnit(): VaultResult<Unit> = when (this) {
            is VaultResult.Done -> VaultResult.Done(Unit)
            is VaultResult.Busy -> this
            is VaultResult.Lost -> this
            VaultResult.Locked -> VaultResult.Locked
            VaultResult.NotStarted -> VaultResult.NotStarted
        }
    }

    private fun store(vault: SecretVault) = SecretStore(vault, UnconfinedTestDispatcher(), pause = { waits += it })

    @BeforeTest fun recordReports() {
        previousLogger = Log.currentLogger
        Log.setLogger(object : LokalLogger {
            override fun d(tag: String?, forceLog: Boolean, message: () -> String) = Unit
            override fun i(tag: String?, forceLog: Boolean, message: () -> String) = Unit
            override fun w(tag: String?, forceLog: Boolean, message: () -> String) { warnings += message() }
            override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) = Unit
            override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) { reports += extras }
        })
    }

    @AfterTest fun restore() {
        Log.setLogger(previousLogger)
        secrets = SecretStore(platformSecretVault(), secretsDispatcher)
    }

    @Test fun aReadIsTheValueNothingOrUnavailable() = runTest {
        assertEquals("token", assertIs<Secret.Found>(store(Scripted(VaultResult.Done("token"))).read(calling, "key")).value)
        assertEquals(Secret.NotStored, store(Scripted(VaultResult.Done(null))).read(calling, "key"))
        assertEquals(Secret.Unavailable, store(Scripted(VaultResult.Locked)).read(calling, "key"))
        assertEquals(Secret.Unavailable, store(Scripted(VaultResult.NotStarted)).read(calling, "key"))
        assertEquals("token", Secret.Found("token").valueOrNull)
        assertNull(Secret.Unavailable.valueOrNull)
        assertFalse("token" in Secret.Found("token").toString())
    }

    @Test fun aBusyKeystoreIsTriedAgainAndTheRecoveryReported() = runTest {
        val vault = Scripted(VaultResult.Busy("first"), VaultResult.Busy("second"), VaultResult.Done("token"))
        assertEquals("token", store(vault).read(calling, "key").valueOrNull)
        assertEquals(3, vault.calls)
        assertEquals(RETRY_WAITS, waits)
        assertEquals(listOf(mapOf("event" to "secrets_retried", "store" to calling, "tries" to "3", "error" to "first")), reports)
    }

    @Test fun aKeystoreThatStaysBusyIsUnavailableAndTheSecretIsKept() = runTest {
        val vault = Scripted(VaultResult.Busy("down"))
        val store = store(vault)
        assertEquals(Secret.Unavailable, store.read(calling, "key"))
        assertEquals(1 + RETRY_WAITS.size, vault.calls)
        assertEquals(listOf(mapOf("event" to "secrets_unavailable", "store" to calling, "tries" to "3", "error" to "down")), reports)
        assertFalse(store.write(calling, "key", "token"))
        assertFalse(store.clear(calling))
        assertTrue(store.keys(calling).isEmpty())
    }

    @Test fun aLockedPhoneIsNotTriedAgain() = runTest {
        val vault = Scripted(VaultResult.Locked)
        assertEquals(Secret.Unavailable, store(vault).read(calling, "key"))
        assertEquals(1, vault.calls)
        assertTrue(waits.isEmpty())
        assertEquals(listOf(mapOf("event" to "secrets_locked", "store" to calling)), reports)
    }

    @Test fun storageUsedBeforeCoreStartedIsUnavailableAndReported() = runTest {
        val store = store(Scripted(VaultResult.NotStarted))
        assertEquals(Secret.Unavailable, store.read(calling, "key"))
        assertFalse(store.write(calling, "key", "token"))
        assertEquals(mapOf("event" to "storage_not_started", "store" to calling), reports.single())
    }

    @Test fun aLostSecretIsNotStoredAndReportedWithItsKeyButNeverItsValue() = runTest {
        assertEquals(Secret.NotStored, store(Scripted(VaultResult.Lost("bad_tag"))).read(calling, "auth_token"))
        assertEquals(listOf(mapOf("event" to "secrets_lost", "store" to calling, "key" to "auth_token", "error" to "bad_tag")), reports)
    }

    @Test fun eachKindOfTroubleIsReportedOncePerRunAndLoggedAfterThat() = runTest {
        val store = store(Scripted(VaultResult.Locked))
        repeat(3) { store.read(calling, "key") }
        store.read(payment, "key")
        assertEquals(1, reports.size)
        assertEquals(3, warnings.size)
    }

    @Test fun nothingIsReportedWhenTheKeystoreAnswersAtOnce() = runTest {
        val store = store(Scripted(VaultResult.Done("token")))
        store.read(calling, "key")
        assertTrue(store.write(calling, "key", "token"))
        assertTrue(store.clear(calling))
        assertEquals(setOf("token"), store.keys(calling))
        assertTrue(reports.isEmpty() && warnings.isEmpty() && waits.isEmpty())
    }

    @Test fun secretsKeptInMemoryAreEachSdksOwn() = runTest {
        SdkSecrets.keepInMemory()
        assertEquals(Secret.NotStored, SdkSecrets.stringFromSdk(calling, "token"))
        assertTrue(SdkSecrets.setStringFromSdk(calling, "token", "calling's"))
        assertTrue(SdkSecrets.setStringFromSdk(calling, "other", "second"))
        assertTrue(SdkSecrets.setStringFromSdk(payment, "token", "payment's"))
        assertEquals("calling's", SdkSecrets.stringFromSdk(calling, "token").valueOrNull)
        assertEquals(setOf("token", "other"), SdkSecrets.keysFromSdk(calling))
        assertTrue(SdkSecrets.setStringFromSdk(calling, "other", null))
        assertEquals(setOf("token"), SdkSecrets.keysFromSdk(calling))
        assertTrue(SdkSecrets.clearFromSdk(calling))
        assertEquals(Secret.NotStored, SdkSecrets.stringFromSdk(calling, "token"))
        assertEquals("payment's", SdkSecrets.stringFromSdk(payment, "token").valueOrNull)
        SdkSecrets.keepInMemory()
        assertEquals(Secret.NotStored, SdkSecrets.stringFromSdk(payment, "token"))
    }

    /** The memory vault has no lock of its own; calls from many threads at once mustn't lose a secret. */
    @Test fun secretsKeptInMemorySurviveCallsFromManyThreadsAtOnce() = runTest {
        SdkSecrets.keepInMemory()
        withContext(Dispatchers.Default) {
            (1..300).map { index -> async { SdkSecrets.setStringFromSdk(calling, "key-$index", "value-$index") } }.awaitAll()
        }
        assertEquals(300, SdkSecrets.keysFromSdk(calling).size)
        assertEquals("value-150", SdkSecrets.stringFromSdk(calling, "key-150").valueOrNull)
    }

    @Test fun aStoreNeedsAValidNameAndASecretAKey() = runTest {
        SdkSecrets.keepInMemory()
        assertFailsWith<IllegalArgumentException> { SdkSecrets.stringFromSdk("a/b", "key") }
        assertFailsWith<IllegalArgumentException> { SdkSecrets.clearFromSdk("") }
        assertFailsWith<IllegalArgumentException> { SdkSecrets.setStringFromSdk(calling, "", "value") }
    }

    /** An app has no secrets here. Only a call the producer compiler plugin rewrote, in an SDK's code, reaches any. */
    @Test fun aCallTheProducerPluginDidNotBuildFails() = runTest {
        val failure = assertFailsWith<IllegalStateException> { SdkSecrets.string("key") }
        assertTrue("producer plugin" in failure.message.orEmpty())
        assertFailsWith<IllegalStateException> { SdkSecrets.setString("key", "value") }
        assertFailsWith<IllegalStateException> { SdkSecrets.keys() }
        assertFailsWith<IllegalStateException> { SdkSecrets.clear() }
    }

    /**
     * Where a store's secrets are kept on the device: its file on Android, its Keychain service on iOS. An app update
     * that changed it would sign its users out, so a failure here isn't fixed by updating the expected text.
     */
    @Test fun secretsAreKeptUnderTheirPublishedName() {
        assertEquals("lokal.secrets.com.example.callingsdk", secretsName("com.example.callingsdk"))
    }
}

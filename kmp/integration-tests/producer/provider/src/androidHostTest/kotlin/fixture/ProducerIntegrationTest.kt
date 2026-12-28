package fixture

import com.lokalapps.sdk.core.logging.*
import com.lokalapps.sdk.core.identity.SdkIdentity
import com.lokalapps.sdk.core.CoreSdkInfo
import com.lokalapps.sdk.core.settings.SdkSettings
import com.lokalapps.sdk.core.settings.CompilerSettingsApi
import com.lokalapps.sdk.core.settings.Secret
import com.lokalapps.sdk.core.settings.SdkFile
import com.lokalapps.sdk.core.settings.SdkFiles
import com.lokalapps.sdk.core.settings.SdkSecrets
import com.lokalapps.sdk.core.settings.SettingsToolingApi
import com.lokalapps.sdk.core.testkit.runSdkTest
import com.example.callingsdk.metadata.m_core.SdkInfo as CoreInfo
import com.example.callingsdk.metadata.m_provider.SdkInfo as ProviderInfo
import kotlin.test.*

class ProducerIntegrationTest {
    @AfterTest fun reset() = Log.setLogger(null)
    @Test fun compiledCallsUseOneConsumerLoggerAndPreserveArguments() {
        val nickname = System.getProperty("expectedNickname")
        val disabled = System.getProperty("identifierDisabled").toBoolean()
        val prefix = if (disabled) "" else "[$nickname] "
        val providerPrefix = if (disabled && !System.getProperty("providerEnabled").toBoolean()) "" else "[$nickname] "
        val messages = mutableListOf<String>()
        val failure = IllegalStateException("failure")
        Log.setLogger(object : LokalLogger {
            override fun d(tag: String?, forceLog: Boolean, message: () -> String) { assertFalse(forceLog); messages += message() }
            override fun i(tag: String?, forceLog: Boolean, message: () -> String) { messages += message() }
            override fun w(tag: String?, forceLog: Boolean, message: () -> String) { messages += message() }
            override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) {
                assertNull(throwable); assertEquals("original", tag); assertTrue(forceLog); messages += message()
            }
            override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) {
                assertSame(failure, throwable); lastExtras = extras; messages += message()
            }
        })
        coreMessage(); providerMessage(); namedArguments(); fatal(failure)
        lambdaReference()(false) { "reference" }
        assertEquals(listOf("${prefix}core", "${providerPrefix}provider", "${prefix}error", "${prefix}nonFatal", "${prefix}reference"), messages)
        if (disabled) assertEquals(mapOf("detail" to "kept"), lastExtras)
        else {
            assertEquals("com.example.callingsdk", lastExtras["sdk"])
            assertEquals(nickname, lastExtras["sdkNickname"])
            assertEquals(":core", lastExtras["sdkModule"])
        }
        assertEquals(SdkIdentity("com.example.callingsdk", nickname), CoreInfo.identity)
        assertEquals(CoreInfo.identity, ProviderInfo.identity)
        assertEquals("1.0.0", CoreInfo.version)
        assertEquals(CoreInfo.version, ProviderInfo.version)
        assertEquals("core", CoreSdkInfo.identity.nickname)
    }
    /** A tag on a level other than `e` survives the rewrite to the SDK's call, with the SDK's prefix on the message. */
    @Test fun aTaggedCallKeepsItsTag() {
        val lines = mutableListOf<Pair<String?, String>>()
        Log.setLogger(object : LokalLogger {
            override fun d(tag: String?, forceLog: Boolean, message: () -> String) = Unit
            override fun i(tag: String?, forceLog: Boolean, message: () -> String) { lines += tag to message() }
            override fun w(tag: String?, forceLog: Boolean, message: () -> String) = Unit
            override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) = Unit
            override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) = Unit
        })
        taggedMessage()
        val (tag, message) = lines.single()
        assertEquals("setup", tag)
        assertTrue(message.endsWith("tagged"))
    }
    private var lastExtras: Map<String, String> = emptyMap()
    @Test fun filteringKeepsMessageLazy() { lazyMessage() }
    /** Settings always use the SDK's own store, shared by its modules, even with the logging prefix off. */
    @OptIn(SettingsToolingApi::class)
    @Test fun settingsUseTheSdksOwnStore() {
        val store = SdkSettings.named("com.example.callingsdk")
        val otherStore = SdkSettings.named("com.example.paymentsdk")
        try {
            saveInCore("first-key", "first-value")
            saveInCore("second-key", "second-value")
            assertEquals("first-value", readInProvider("first-key"))
            assertEquals("second-value", readInProvider("second-key"))
            assertEquals("first-value", store.string("first-key"))
            assertEquals("second-value", store.string("second-key"))
            assertNull(otherStore.string("first-key"))
            assertNull(otherStore.string("second-key"))
            saveInCore("first-key", null)
            assertNull(readInProvider("first-key"))
            assertEquals("second-value", readInProvider("second-key"))
        } finally {
            saveInCore("first-key", null)
            saveInCore("second-key", null)
        }
    }
    /** Every settings function is rewritten to the SDK's store: typed values, the keys and clearing. */
    @OptIn(SettingsToolingApi::class)
    @Test fun everySettingsFunctionUsesTheSdksOwnStore() {
        val store = SdkSettings.named("com.example.callingsdk")
        val otherStore = SdkSettings.named("com.example.paymentsdk")
        try {
            otherStore.setString("flag", "theirs")
            saveEveryTypeInCore()
            assertEquals(listOf<Any?>(true, 3, 4L, 0.5), everyTypeInProvider())
            assertEquals(setOf("flag", "count", "big", "ratio"), keysInProvider())
            assertEquals("true", store.string("flag"))
            clearInCore()
            assertTrue(keysInProvider().isEmpty())
            assertEquals(listOf<Any?>(null, null, null, null), everyTypeInProvider())
            assertEquals("theirs", otherStore.string("flag"))
        } finally {
            clearInCore()
            otherStore.clear()
        }
    }

    /** `SdkSecrets`' suspending calls are rewritten to the SDK's own secrets, shared by its modules and no one else's. */
    @OptIn(CompilerSettingsApi::class)
    @Test fun secretsAreTheSdksOwn() = runSdkTest {
        assertTrue(SdkSecrets.setStringFromSdk("com.example.paymentsdk", "token", "theirs"))
        assertEquals(Secret.NotStored, secretInProvider("token"))
        assertTrue(saveSecretInCore("token", "ours"))
        assertTrue(saveSecretInCore("second", "also ours"))
        assertEquals("ours", secretInProvider("token").valueOrNull)
        assertEquals(setOf("token", "second"), secretKeysInProvider())
        assertEquals("ours", SdkSecrets.stringFromSdk("com.example.callingsdk", "token").valueOrNull)
        assertTrue(saveSecretInCore("second", null))
        assertEquals(setOf("token"), secretKeysInProvider())
        assertTrue(clearSecretsInCore())
        assertEquals(Secret.NotStored, secretInProvider("token"))
        assertEquals("theirs", SdkSecrets.stringFromSdk("com.example.paymentsdk", "token").valueOrNull)
    }

    /** `SdkFiles`' suspending calls are rewritten to the SDK's own files, shared by its modules and no one else's. */
    @OptIn(CompilerSettingsApi::class)
    @Test fun filesAreTheSdksOwn() = runSdkTest {
        assertTrue(SdkFiles.writeFromSdk("com.example.paymentsdk", "reports", "one.json", "theirs"))
        assertEquals(SdkFile.NotStored, fileInProvider("reports", "one.json"))
        assertTrue(saveFileInCore("reports", "one.json", "ours"))
        assertTrue(saveFileInCore("reports", "two.json", "also ours"))
        assertTrue(saveFileInCore("drafts", "one.json", "a draft"))
        assertEquals("ours", fileInProvider("reports", "one.json").textOrNull)
        assertEquals(setOf("one.json", "two.json"), fileNamesInProvider("reports"))
        assertEquals("ours", SdkFiles.readFromSdk("com.example.callingsdk", "reports", "one.json").textOrNull)
        assertTrue(deleteFileInCore("reports", "two.json"))
        assertEquals(setOf("one.json"), fileNamesInProvider("reports"))
        assertTrue(clearFilesInCore("reports"))
        assertEquals(SdkFile.NotStored, fileInProvider("reports", "one.json"))
        assertEquals("a draft", fileInProvider("drafts", "one.json").textOrNull)
        assertEquals("theirs", SdkFiles.readFromSdk("com.example.paymentsdk", "reports", "one.json").textOrNull)
    }
}

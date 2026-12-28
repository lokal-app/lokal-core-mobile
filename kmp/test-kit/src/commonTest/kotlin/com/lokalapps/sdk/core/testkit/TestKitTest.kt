package com.lokalapps.sdk.core.testkit

import com.lokalapps.sdk.core.logging.Log
import com.lokalapps.sdk.core.settings.SdkFile
import com.lokalapps.sdk.core.settings.SdkFiles
import com.lokalapps.sdk.core.settings.SdkSecrets
import com.lokalapps.sdk.core.settings.Secret
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.*

class TestKitTest {
    @Test fun runSdkTestRecordsLogsAndPutsTheOldLoggerBack() {
        val before = Log.currentLogger
        runSdkTest { logger ->
            Log.i { "hello" }
            Log.e(throwable = IllegalStateException("boom")) { "failed" }
            assertEquals(listOf("hello"), logger.messages(RecordingLogger.Level.INFO))
            assertEquals("boom", logger.entries.last().throwable?.message)
        }
        assertSame(before, Log.currentLogger)
    }

    @Test fun mainFollowsTheTestsVirtualTime() = runSdkTest {
        var done = false
        backgroundScope.launch(Dispatchers.Main) { delay(1_000); done = true }
        runCurrent()
        assertFalse(done)
        advanceTimeBy(1_001); runCurrent()
        assertTrue(done)
    }

    /** CORE-105: work left on Main is cancelled on the test's Main, not on the real one, and logs to the test's logger. */
    @Test fun mainWorkLeftWhenTheTestEndsIsCancelledOnTheTestsMain() {
        var logger: RecordingLogger? = null
        runSdkTest { recording ->
            logger = recording
            backgroundScope.launch(Dispatchers.Main) {
                try { delay(5_000) } finally { Log.i { "cancelled on Main" } }
            }
            runCurrent()
        }
        assertEquals(listOf("cancelled on Main"), assertNotNull(logger).messages(RecordingLogger.Level.INFO))
    }

    @OptIn(com.lokalapps.sdk.core.settings.CompilerSettingsApi::class)
    @Test fun eachTestStartsWithNoSecretsAndKeepsItsOwnInMemory() {
        runSdkTest {
            assertEquals(Secret.NotStored, SdkSecrets.stringFromSdk("com.example.sdk", "token"))
            assertTrue(SdkSecrets.setStringFromSdk("com.example.sdk", "token", "saved"))
            assertEquals("saved", SdkSecrets.stringFromSdk("com.example.sdk", "token").valueOrNull)
        }
        runSdkTest { assertEquals(Secret.NotStored, SdkSecrets.stringFromSdk("com.example.sdk", "token")) }
    }

    @OptIn(com.lokalapps.sdk.core.settings.CompilerSettingsApi::class)
    @Test fun eachTestStartsWithNoFilesAndKeepsItsOwnInMemory() {
        runSdkTest {
            assertEquals(SdkFile.NotStored, SdkFiles.readFromSdk("com.example.sdk", "reports", "one.json"))
            assertTrue(SdkFiles.writeFromSdk("com.example.sdk", "reports", "one.json", "saved"))
            assertEquals("saved", SdkFiles.readFromSdk("com.example.sdk", "reports", "one.json").textOrNull)
        }
        runSdkTest { assertTrue(SdkFiles.namesFromSdk("com.example.sdk", "reports").isEmpty()) }
    }

    @Test fun jsonHelpersBuildObjectsAndCheckExactKeys() {
        assertEquals(jsonObjectOf("a" to JsonPrimitive("1")), jsonOf("a" to "1"))
        assertWireKeys(jsonOf("a" to "1", "b" to "2"), "a", "b")
        assertFailsWith<AssertionError> { assertWireKeys(jsonOf("a" to "1"), "a", "b") }
    }
}

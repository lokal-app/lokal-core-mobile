package com.lokalapps.sdk.core.testkit

import com.lokalapps.sdk.core.logging.Log
import com.lokalapps.sdk.core.settings.SdkFiles
import com.lokalapps.sdk.core.settings.SdkSecrets
import com.lokalapps.sdk.core.settings.SettingsToolingApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * Runs [body] as a coroutine test, with what most SDK tests need:
 * - a fresh [RecordingLogger] installed as Core's logger, passed to [body];
 * - `Dispatchers.Main` running on the test's own scheduler, so SDK work on Main and its
 *   delays follow virtual time (`runCurrent()`, `advanceTimeBy(...)`);
 * - `SdkSecrets` kept in memory and empty, since a test has no phone's keystore: the SDK's code saves and reads its
 *   secrets as in an app, and each test starts with none;
 * - `SdkFiles` kept in memory and empty in the same way, so a test leaves no file on the computer or the simulator.
 *
 * The logger and Main are put back afterwards, even when the test fails. That happens after `runTest` has cancelled the test's
 * leftover coroutines, such as `backgroundScope`'s, so they still run on the test's Main and log to its logger.
 */
@OptIn(ExperimentalCoroutinesApi::class, SettingsToolingApi::class)
fun runSdkTest(body: suspend TestScope.(RecordingLogger) -> Unit): TestResult {
    val logger = RecordingLogger()
    val previous = Log.currentLogger
    val main = StandardTestDispatcher()
    Log.setLogger(logger)
    Dispatchers.setMain(main)
    SdkSecrets.keepInMemory()
    SdkFiles.keepInMemory()
    // Android and iOS only: runTest returns when the test is done, so this finally runs after it.
    try {
        return runTest(main) { body(logger) }
    } finally {
        Dispatchers.resetMain()
        Log.setLogger(previous)
    }
}

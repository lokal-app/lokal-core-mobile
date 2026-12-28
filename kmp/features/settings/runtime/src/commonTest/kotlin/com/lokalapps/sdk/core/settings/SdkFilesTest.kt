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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

@OptIn(CompilerSettingsApi::class, SettingsToolingApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SdkFilesTest {
    private val calling = "com.example.callingsdk"
    private val payment = "com.example.paymentsdk"

    /** Each non-fatal's event with its details, in order. */
    private val reports = mutableListOf<Map<String, String>>()
    private val warnings = mutableListOf<String>()
    private var previousLogger: LokalLogger? = null

    /** A vault that gives one [answer] to every call. A read's text is also the one name a folder lists. */
    private class Scripted(private val answer: FilesResult<String?>) : FileVault {
        var calls = 0
        override fun read(store: String, folder: String, name: String): FilesResult<String?> = answer.also { calls++ }
        override fun write(store: String, folder: String, name: String, text: String): FilesResult<Unit> = unit()
        override fun delete(store: String, folder: String, name: String): FilesResult<Unit> = unit()
        override fun names(store: String, folder: String): FilesResult<Set<String>> = when (answer) {
            is FilesResult.Done -> FilesResult.Done(setOfNotNull(answer.value))
            is FilesResult.Failed -> answer
            FilesResult.NotStarted -> FilesResult.NotStarted
        }.also { calls++ }
        override fun clear(store: String, folder: String): FilesResult<Unit> = unit()
        private fun unit(): FilesResult<Unit> = when (answer) {
            is FilesResult.Done -> FilesResult.Done(Unit)
            is FilesResult.Failed -> answer
            FilesResult.NotStarted -> FilesResult.NotStarted
        }.also { calls++ }
    }

    private fun store(vault: FileVault) = FileStore(vault, UnconfinedTestDispatcher())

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
        files = FileStore(platformFileVault(), secretsDispatcher)
    }

    @Test fun aReadIsTheTextNothingOrUnavailable() = runTest {
        assertEquals("{\"a\":1}", assertIs<SdkFile.Found>(store(Scripted(FilesResult.Done("{\"a\":1}"))).read(calling, "reports", "one.json")).text)
        assertEquals(SdkFile.NotStored, store(Scripted(FilesResult.Done(null))).read(calling, "reports", "one.json"))
        assertEquals(SdkFile.Unavailable, store(Scripted(FilesResult.Failed("IOException"))).read(calling, "reports", "one.json"))
        assertEquals(SdkFile.Unavailable, store(Scripted(FilesResult.NotStarted)).read(calling, "reports", "one.json"))
        assertEquals("text", SdkFile.Found("text").textOrNull)
        assertNull(SdkFile.NotStored.textOrNull)
        assertNull(SdkFile.Unavailable.textOrNull)
        assertEquals("Found(9 chars)", SdkFile.Found("some text").toString())
    }

    @Test fun aFileSystemErrorIsUnavailableAndReportedWithTheStoreAndTheError() = runTest {
        val vault = Scripted(FilesResult.Failed("IOException"))
        val store = store(vault)
        assertEquals(SdkFile.Unavailable, store.read(calling, "reports", "one.json"))
        assertEquals(1, vault.calls)
        assertEquals(listOf(mapOf("event" to "files_unavailable", "store" to calling, "error" to "IOException")), reports)
        assertFalse(store.write(calling, "reports", "one.json", "text"))
        assertFalse(store.delete(calling, "reports", "one.json"))
        assertFalse(store.clear(calling, "reports"))
        assertTrue(store.names(calling, "reports").isEmpty())
    }

    @Test fun storageUsedBeforeCoreStartedIsUnavailableAndReported() = runTest {
        val store = store(Scripted(FilesResult.NotStarted))
        assertEquals(SdkFile.Unavailable, store.read(calling, "reports", "one.json"))
        assertFalse(store.write(calling, "reports", "one.json", "text"))
        assertEquals(mapOf("event" to "storage_not_started", "store" to calling), reports.single())
    }

    @Test fun eachKindOfTroubleIsReportedOncePerRunAndLoggedAfterThat() = runTest {
        val store = store(Scripted(FilesResult.Failed("IOException")))
        repeat(3) { store.read(calling, "reports", "one.json") }
        store.write(payment, "reports", "one.json", "text")
        assertEquals(1, reports.size)
        assertEquals(3, warnings.size)
    }

    @Test fun aReportNeverCarriesAFilesText() = runTest {
        val store = store(Scripted(FilesResult.Failed("IOException")))
        repeat(2) { store.write(calling, "reports", "one.json", "the-file's-text") }
        assertEquals(1, reports.size)
        assertEquals(1, warnings.size)
        assertFalse((reports.flatMap { it.values } + warnings).any { "the-file's-text" in it })
    }

    @Test fun nothingIsReportedWhenStorageAnswers() = runTest {
        val store = store(Scripted(FilesResult.Done("one.json")))
        store.read(calling, "reports", "one.json")
        assertTrue(store.write(calling, "reports", "one.json", "text"))
        assertTrue(store.delete(calling, "reports", "one.json"))
        assertTrue(store.clear(calling, "reports"))
        assertEquals(setOf("one.json"), store.names(calling, "reports"))
        assertTrue(reports.isEmpty() && warnings.isEmpty())
    }

    @Test fun aFileIsWrittenReplacedListedAndDeleted() = runTest {
        SdkFiles.keepInMemory()
        assertEquals(SdkFile.NotStored, SdkFiles.readFromSdk(calling, "reports", "one.json"))
        assertTrue(SdkFiles.namesFromSdk(calling, "reports").isEmpty())
        assertTrue(SdkFiles.writeFromSdk(calling, "reports", "one.json", "first"))
        assertTrue(SdkFiles.writeFromSdk(calling, "reports", "two.json", "second"))
        assertEquals("first", SdkFiles.readFromSdk(calling, "reports", "one.json").textOrNull)
        assertTrue(SdkFiles.writeFromSdk(calling, "reports", "one.json", "replaced"))
        assertEquals("replaced", SdkFiles.readFromSdk(calling, "reports", "one.json").textOrNull)
        assertEquals(setOf("one.json", "two.json"), SdkFiles.namesFromSdk(calling, "reports"))
        assertTrue(SdkFiles.deleteFromSdk(calling, "reports", "one.json"))
        assertEquals(SdkFile.NotStored, SdkFiles.readFromSdk(calling, "reports", "one.json"))
        assertEquals(setOf("two.json"), SdkFiles.namesFromSdk(calling, "reports"))
        // Gone is the answer wanted, so a file that was never there is deleted too.
        assertTrue(SdkFiles.deleteFromSdk(calling, "reports", "never-there.json"))
        assertTrue(SdkFiles.writeFromSdk(calling, "reports", "empty.json", ""))
        assertEquals("", SdkFiles.readFromSdk(calling, "reports", "empty.json").textOrNull)
        SdkFiles.keepInMemory()
        assertTrue(SdkFiles.namesFromSdk(calling, "reports").isEmpty())
    }

    @Test fun filesAreEachSdksOwn() = runTest {
        SdkFiles.keepInMemory()
        assertTrue(SdkFiles.writeFromSdk(calling, "reports", "one.json", "calling's"))
        assertTrue(SdkFiles.writeFromSdk(payment, "reports", "one.json", "payment's"))
        assertEquals("calling's", SdkFiles.readFromSdk(calling, "reports", "one.json").textOrNull)
        assertEquals("payment's", SdkFiles.readFromSdk(payment, "reports", "one.json").textOrNull)
        assertTrue(SdkFiles.deleteFromSdk(calling, "reports", "one.json"))
        assertEquals(setOf("one.json"), SdkFiles.namesFromSdk(payment, "reports"))
        assertTrue(SdkFiles.clearFromSdk(payment, "reports"))
        assertTrue(SdkFiles.namesFromSdk(payment, "reports").isEmpty())
    }

    @Test fun aFolderIsApartFromTheSdksOtherFolders() = runTest {
        SdkFiles.keepInMemory()
        assertTrue(SdkFiles.writeFromSdk(calling, "reports", "one.json", "a report"))
        assertTrue(SdkFiles.writeFromSdk(calling, "drafts", "one.json", "a draft"))
        assertTrue(SdkFiles.writeFromSdk(calling, "drafts", "two.json", "another"))
        assertEquals("a report", SdkFiles.readFromSdk(calling, "reports", "one.json").textOrNull)
        assertEquals(setOf("one.json"), SdkFiles.namesFromSdk(calling, "reports"))
        assertTrue(SdkFiles.clearFromSdk(calling, "drafts"))
        assertTrue(SdkFiles.namesFromSdk(calling, "drafts").isEmpty())
        assertEquals("a report", SdkFiles.readFromSdk(calling, "reports", "one.json").textOrNull)
    }

    /** The memory vault has no lock of its own; calls from many threads at once mustn't lose a file. */
    @Test fun filesKeptInMemorySurviveCallsFromManyThreadsAtOnce() = runTest {
        SdkFiles.keepInMemory()
        withContext(Dispatchers.Default) {
            (1..300).map { index -> async { SdkFiles.writeFromSdk(calling, "reports", "file-$index", "text-$index") } }.awaitAll()
        }
        assertEquals(300, SdkFiles.namesFromSdk(calling, "reports").size)
        assertEquals("text-150", SdkFiles.readFromSdk(calling, "reports", "file-150").textOrNull)
    }

    @Test fun aStoreAFolderAndAFileEachNeedAValidName() = runTest {
        SdkFiles.keepInMemory()
        val bad = listOf("", ".", "..", "a/b", "a\\b", "a b", "../up", "name~", "é", "a".repeat(101))
        for (name in bad) {
            assertFailsWith<IllegalArgumentException>(name) { SdkFiles.readFromSdk(name, "reports", "one.json") }
            assertFailsWith<IllegalArgumentException>(name) { SdkFiles.readFromSdk(calling, name, "one.json") }
            assertFailsWith<IllegalArgumentException>(name) { SdkFiles.readFromSdk(calling, "reports", name) }
            assertFailsWith<IllegalArgumentException>(name) { SdkFiles.writeFromSdk(calling, "reports", name, "text") }
            assertFailsWith<IllegalArgumentException>(name) { SdkFiles.writeFromSdk(calling, name, "one.json", "text") }
            assertFailsWith<IllegalArgumentException>(name) { SdkFiles.deleteFromSdk(calling, "reports", name) }
            assertFailsWith<IllegalArgumentException>(name) { SdkFiles.namesFromSdk(calling, name) }
            assertFailsWith<IllegalArgumentException>(name) { SdkFiles.clearFromSdk(calling, name) }
            assertFailsWith<IllegalArgumentException>(name) { SdkFiles.clearFromSdk(name, "reports") }
        }
        assertTrue(SdkFiles.namesFromSdk(calling, "reports").isEmpty())
        val good = listOf("a", "one.json", "A-b_c.9", "...", ".hidden", "a".repeat(100))
        for (name in good) assertTrue(SdkFiles.writeFromSdk(calling, name, name, "text"), name)
    }

    /** An app has no files here. Only a call the producer compiler plugin rewrote, in an SDK's code, reaches any. */
    @Test fun aCallTheProducerPluginDidNotBuildFails() = runTest {
        val failure = assertFailsWith<IllegalStateException> { SdkFiles.read("reports", "one.json") }
        assertTrue("producer plugin" in failure.message.orEmpty())
        assertFailsWith<IllegalStateException> { SdkFiles.write("reports", "one.json", "text") }
        assertFailsWith<IllegalStateException> { SdkFiles.delete("reports", "one.json") }
        assertFailsWith<IllegalStateException> { SdkFiles.names("reports") }
        assertFailsWith<IllegalStateException> { SdkFiles.clear("reports") }
    }

    /**
     * Where a folder's files are kept on the device, under the app's no-backup directory on Android and under
     * Application Support on iOS. An app update that changed it would lose the files its users have, so a failure
     * here isn't fixed by updating the expected text.
     */
    @Test fun filesAreKeptUnderTheirPublishedPath() {
        assertEquals("lokal/files/com.example.callingsdk/reports", filesPath("com.example.callingsdk", "reports"))
    }
}

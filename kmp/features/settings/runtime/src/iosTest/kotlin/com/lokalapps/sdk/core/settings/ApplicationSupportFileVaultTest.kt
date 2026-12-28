@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.lokalapps.sdk.core.settings

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.stringWithContentsOfFile

/**
 * iOS's files, in a temporary directory in place of Application Support. The simulator has no lock screen, so what a
 * locked phone does isn't checked here.
 */
class ApplicationSupportFileVaultTest {
    private val manager = NSFileManager.defaultManager
    private val root = NSTemporaryDirectory() + "lokal-files-test-" + NSUUID().UUIDString
    private val vault = ApplicationSupportFileVault { root }
    private val calling = "com.example.callingsdk"
    private val payment = "com.example.paymentsdk"

    @AfterTest fun removeFiles() { manager.removeItemAtPath(root, error = null) }

    /** The answer, or a failure that says what the file system's error was. */
    private fun <T> done(result: FilesResult<T>): T = when (result) {
        is FilesResult.Done -> result.value
        is FilesResult.Failed -> fail("the file system answered ${result.error}")
        FilesResult.NotStarted -> fail("not started")
    }

    private fun read(store: String, folder: String, name: String): String? = done(vault.read(store, folder, name))
    private fun write(store: String, folder: String, name: String, text: String) = done(vault.write(store, folder, name, text))
    private fun names(store: String, folder: String): Set<String> = done(vault.names(store, folder))
    private fun folder(store: String, folder: String) = "$root/lokal/files/$store/$folder"
    private fun listed(path: String): List<String> = manager.contentsOfDirectoryAtPath(path, error = null).orEmpty().filterIsInstance<String>()
    private fun put(path: String, text: String) {
        @Suppress("CAST_NEVER_SUCCEEDS")
        assertTrue(manager.createFileAtPath(path, contents = (text as NSString).dataUsingEncoding(NSUTF8StringEncoding), attributes = null))
    }
    private fun makeDirectory(path: String) {
        assertTrue(manager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null))
    }

    @Test fun aFileIsSavedReadReplacedAndDeleted() {
        assertNull(read(calling, "reports", "one.json"))
        assertTrue(names(calling, "reports").isEmpty())
        write(calling, "reports", "one.json", "first")
        assertEquals("first", read(calling, "reports", "one.json"))
        write(calling, "reports", "one.json", "{\"note\":\"second ✓ 日本語\"}\nline two")
        assertEquals("{\"note\":\"second ✓ 日本語\"}\nline two", read(calling, "reports", "one.json"))
        write(calling, "reports", "empty.json", "")
        assertEquals("", read(calling, "reports", "empty.json"))
        assertEquals(setOf("one.json", "empty.json"), names(calling, "reports"))
        done(vault.delete(calling, "reports", "one.json"))
        assertNull(read(calling, "reports", "one.json"))
        assertEquals(setOf("empty.json"), names(calling, "reports"))
        // Deleting a file that isn't there is done too.
        done(vault.delete(calling, "reports", "one.json"))
        done(vault.delete(calling, "never-made", "one.json"))
    }

    /**
     * A file is at its published path, as the text given. An app update that moved it would lose the files its users
     * have, so a failure here isn't fixed by updating the expected text.
     */
    @Test fun aFileIsAtItsPublishedPathAsItsText() {
        write(calling, "reports", "one.json", "{\"a\":1}")
        val saved = NSString.stringWithContentsOfFile("$root/lokal/files/com.example.callingsdk/reports/one.json", encoding = NSUTF8StringEncoding, error = null)
        assertEquals("{\"a\":1}", saved)
        assertEquals(listOf("one.json"), listed(folder(calling, "reports")))
        // A fresh vault, as after the app restarts, reads it.
        assertEquals("{\"a\":1}", done(ApplicationSupportFileVault { root }.read(calling, "reports", "one.json")))
    }

    @Test fun aFileOfAMegabyteIsReadBackWhole() {
        val text = "0123456789abcdef".repeat(65_536)
        write(calling, "reports", "large.json", text)
        assertEquals(text, read(calling, "reports", "large.json"))
    }

    /** The mark is on `lokal/files`, which covers every SDK's folders. `lokal` beside it keeps the secrets' install marker, which a backup does hold. */
    @Test fun filesAreExcludedFromBackupAndTheDirectoryAboveThemIsNot() {
        write(calling, "reports", "one.json", "text")
        assertEquals(true, excludedFromBackup("$root/lokal/files"))
        assertEquals(false, excludedFromBackup("$root/lokal"))
    }

    private fun excludedFromBackup(path: String): Boolean? = memScoped {
        val value = alloc<ObjCObjectVar<Any?>>()
        assertTrue(NSURL.fileURLWithPath(path).getResourceValue(value.ptr, forKey = NSURLIsExcludedFromBackupKey, error = null))
        value.value as? Boolean
    }

    /**
     * The simulator keeps no protection for a file, so there's none to read back here. On a phone it would be
     * "complete until first user authentication". This checks only that asking for it doesn't get in a write's way.
     */
    @Test fun aFilesProtectionIsTheOneAskedForWhereTheSystemKeepsOne() {
        write(calling, "reports", "one.json", "text")
        val protection = manager.attributesOfItemAtPath(folder(calling, "reports") + "/one.json", error = null)?.get(NSFileProtectionKey)
        if (protection == null) {
            println("ApplicationSupportFileVaultTest: no file protection here; it wasn't checked")
            return
        }
        assertEquals("NSFileProtectionCompleteUntilFirstUserAuthentication", protection)
    }

    @Test fun eachStoreAndEachFolderHasItsOwnFilesAndClearingOneLeavesTheOthers() {
        write(calling, "reports", "one.json", "calling's report")
        write(calling, "reports", "two.json", "another")
        write(calling, "drafts", "one.json", "calling's draft")
        write(payment, "reports", "one.json", "payment's report")
        assertEquals(setOf("one.json", "two.json"), names(calling, "reports"))
        assertEquals(setOf("one.json"), names(calling, "drafts"))
        done(vault.clear(calling, "reports"))
        assertTrue(names(calling, "reports").isEmpty())
        assertNull(read(calling, "reports", "one.json"))
        assertFalse(manager.fileExistsAtPath(folder(calling, "reports")))
        assertEquals("calling's draft", read(calling, "drafts", "one.json"))
        assertEquals("payment's report", read(payment, "reports", "one.json"))
        // A folder that's already gone is cleared, and it can be written to again.
        done(vault.clear(calling, "reports"))
        write(calling, "reports", "one.json", "again")
        assertEquals("again", read(calling, "reports", "one.json"))
    }

    /** What a write that was cut short leaves behind is never listed, and it's removed with its file or its folder. */
    @Test fun aTemporaryFileIsNeverListed() {
        write(calling, "reports", "one.json", "text")
        put(folder(calling, "reports") + "/one.json~", "half")
        put(folder(calling, "reports") + "/two.json~", "half")
        assertEquals(setOf("one.json"), names(calling, "reports"))
        assertNull(read(calling, "reports", "two.json"))
        done(vault.delete(calling, "reports", "one.json"))
        assertEquals(listOf("two.json~"), listed(folder(calling, "reports")))
        done(vault.clear(calling, "reports"))
        assertFalse(manager.fileExistsAtPath(folder(calling, "reports")))
    }

    @Test fun aWriteLeavesNoTemporaryFile() {
        write(calling, "reports", "one.json", "first")
        write(calling, "reports", "one.json", "second")
        assertEquals(listOf("one.json"), listed(folder(calling, "reports")))
    }

    @Test fun aFailedRenameSavesNothingAndLeavesNoTemporaryFile() {
        // A directory where the file would be: the temporary file can't be renamed onto it.
        makeDirectory(folder(calling, "reports") + "/one.json")
        val failure = assertIs<FilesResult.Failed>(vault.write(calling, "reports", "one.json", "text"))
        assertTrue(failure.error.startsWith("errno "), failure.error)
        assertEquals(listOf("one.json"), listed(folder(calling, "reports")))
        assertTrue(names(calling, "reports").isEmpty())
    }

    @Test fun aWriteThatFailsLeavesTheOldFile() {
        write(calling, "reports", "one.json", "old")
        // A directory with something in it where the file's replacement is written first, so the new text can't be saved.
        makeDirectory(folder(calling, "reports") + "/one.json~")
        put(folder(calling, "reports") + "/one.json~/kept", "x")
        assertIs<FilesResult.Failed>(vault.write(calling, "reports", "one.json", "new"))
        assertEquals("old", read(calling, "reports", "one.json"))
        assertEquals(setOf("one.json"), names(calling, "reports"))
    }

    @Test fun aDirectoryThatCannotBeMadeIsAFailure() {
        // A file where Application Support would be: no directory can be made in it.
        val blocked = NSTemporaryDirectory() + "lokal-files-test-blocked-" + NSUUID().UUIDString
        put(blocked, "x")
        try {
            val vault = ApplicationSupportFileVault { blocked }
            val failure = assertIs<FilesResult.Failed>(vault.write(calling, "reports", "one.json", "text"))
            assertTrue(failure.error.startsWith("NSCocoaErrorDomain "), failure.error)
            // The system doesn't say "no such file" for a path that runs through a file, so a read fails too.
            assertIs<FilesResult.Failed>(vault.read(calling, "reports", "one.json"))
        } finally {
            manager.removeItemAtPath(blocked, error = null)
        }
    }

    @Test fun aFileThatIsNotTextIsAFailureAndCanBeDeleted() {
        write(calling, "reports", "one.json", "text")
        val bytes = byteArrayOf(0xC3.toByte(), 0x28, 0xFF.toByte())
        val data = memScoped { platform.Foundation.NSData.create(bytes = allocArrayOf(bytes), length = bytes.size.toULong()) }
        assertTrue(manager.createFileAtPath(folder(calling, "reports") + "/one.json", contents = data, attributes = null))
        assertEquals("not_text", assertIs<FilesResult.Failed>(vault.read(calling, "reports", "one.json")).error)
        done(vault.delete(calling, "reports", "one.json"))
        assertNull(read(calling, "reports", "one.json"))
    }

    @Test fun withoutApplicationSupportThereIsNowhereToKeepFiles() {
        val nowhere = ApplicationSupportFileVault { null }
        assertEquals("no_application_support", assertIs<FilesResult.Failed>(nowhere.read(calling, "reports", "one.json")).error)
        assertIs<FilesResult.Failed>(nowhere.write(calling, "reports", "one.json", "text"))
        assertIs<FilesResult.Failed>(nowhere.delete(calling, "reports", "one.json"))
        assertIs<FilesResult.Failed>(nowhere.names(calling, "reports"))
        assertIs<FilesResult.Failed>(nowhere.clear(calling, "reports"))
    }
}

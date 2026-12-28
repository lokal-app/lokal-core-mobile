package com.lokalapps.sdk.core.settings

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Android's files, in a temporary directory on the computer in place of the app's no-backup directory. */
class DirectoryFileVaultTest {
    private val root: File = Files.createTempDirectory("files").toFile()
    private val vault = DirectoryFileVault { root }
    private val calling = "com.example.callingsdk"
    private val payment = "com.example.paymentsdk"

    @AfterTest fun removeFiles() { root.deleteRecursively() }

    private fun read(store: String, folder: String, name: String): String? =
        assertIs<FilesResult.Done<String?>>(vault.read(store, folder, name)).value
    private fun write(store: String, folder: String, name: String, text: String) {
        assertIs<FilesResult.Done<Unit>>(vault.write(store, folder, name, text))
    }
    private fun names(store: String, folder: String): Set<String> = assertIs<FilesResult.Done<Set<String>>>(vault.names(store, folder)).value
    private fun folder(store: String, folder: String) = File(root, "lokal/files/$store/$folder")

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
        assertIs<FilesResult.Done<Unit>>(vault.delete(calling, "reports", "one.json"))
        assertNull(read(calling, "reports", "one.json"))
        assertEquals(setOf("empty.json"), names(calling, "reports"))
        // Deleting a file that isn't there is done too.
        assertIs<FilesResult.Done<Unit>>(vault.delete(calling, "reports", "one.json"))
        assertIs<FilesResult.Done<Unit>>(vault.delete(calling, "never-made", "one.json"))
    }

    /**
     * A file is at its published path, as the text given. An app update that moved it would lose the files its users
     * have, so a failure here isn't fixed by updating the expected text.
     */
    @Test fun aFileIsAtItsPublishedPathAsItsText() {
        write(calling, "reports", "one.json", "{\"a\":1}")
        val file = File(root, "lokal/files/com.example.callingsdk/reports/one.json")
        assertEquals("{\"a\":1}", file.readText())
        assertEquals(listOf("one.json"), folder(calling, "reports").list().orEmpty().toList())
        // A fresh vault, as after the app restarts, reads it.
        assertEquals("{\"a\":1}", assertIs<FilesResult.Done<String?>>(DirectoryFileVault { root }.read(calling, "reports", "one.json")).value)
    }

    @Test fun aFileOfAMegabyteIsReadBackWhole() {
        val text = "0123456789abcdef".repeat(65_536)
        write(calling, "reports", "large.json", text)
        assertEquals(text, read(calling, "reports", "large.json"))
    }

    @Test fun eachStoreAndEachFolderHasItsOwnFilesAndClearingOneLeavesTheOthers() {
        write(calling, "reports", "one.json", "calling's report")
        write(calling, "reports", "two.json", "another")
        write(calling, "drafts", "one.json", "calling's draft")
        write(payment, "reports", "one.json", "payment's report")
        assertEquals(setOf("one.json", "two.json"), names(calling, "reports"))
        assertEquals(setOf("one.json"), names(calling, "drafts"))
        assertIs<FilesResult.Done<Unit>>(vault.clear(calling, "reports"))
        assertTrue(names(calling, "reports").isEmpty())
        assertNull(read(calling, "reports", "one.json"))
        assertFalse(folder(calling, "reports").exists())
        assertEquals("calling's draft", read(calling, "drafts", "one.json"))
        assertEquals("payment's report", read(payment, "reports", "one.json"))
        // A folder that's already gone is cleared, and it can be written to again.
        assertIs<FilesResult.Done<Unit>>(vault.clear(calling, "reports"))
        write(calling, "reports", "one.json", "again")
        assertEquals("again", read(calling, "reports", "one.json"))
    }

    /** What a write that was cut short leaves behind is never listed, and it's removed with its file or its folder. */
    @Test fun aTemporaryFileIsNeverListed() {
        write(calling, "reports", "one.json", "text")
        File(folder(calling, "reports"), "one.json~").writeText("half")
        File(folder(calling, "reports"), "two.json~").writeText("half")
        assertEquals(setOf("one.json"), names(calling, "reports"))
        assertNull(read(calling, "reports", "two.json"))
        assertIs<FilesResult.Done<Unit>>(vault.delete(calling, "reports", "one.json"))
        assertEquals(listOf("two.json~"), folder(calling, "reports").list().orEmpty().toList())
        assertIs<FilesResult.Done<Unit>>(vault.clear(calling, "reports"))
        assertFalse(folder(calling, "reports").exists())
    }

    @Test fun aWriteLeavesNoTemporaryFile() {
        write(calling, "reports", "one.json", "first")
        write(calling, "reports", "one.json", "second")
        assertEquals(listOf("one.json"), folder(calling, "reports").list().orEmpty().toList())
    }

    @Test fun aFailedRenameSavesNothingAndLeavesNoTemporaryFile() {
        // A directory with something in it, where the file would be: the temporary file can't be renamed onto it.
        val blocker = File(folder(calling, "reports"), "one.json").apply { mkdirs() }
        File(blocker, "kept").writeText("x")
        assertEquals("IOException", assertIs<FilesResult.Failed>(vault.write(calling, "reports", "one.json", "text")).error)
        assertEquals(listOf("one.json"), folder(calling, "reports").list().orEmpty().toList())
        assertTrue(names(calling, "reports").isEmpty())
        assertNull(read(calling, "reports", "one.json"))
    }

    @Test fun aWriteThatFailsLeavesTheOldFile() {
        write(calling, "reports", "one.json", "old")
        // A directory where the file's replacement is written first, so the new text can't be saved.
        val blocker = File(folder(calling, "reports"), "one.json~").apply { mkdirs() }
        File(blocker, "kept").writeText("x")
        assertIs<FilesResult.Failed>(vault.write(calling, "reports", "one.json", "new"))
        assertEquals("old", read(calling, "reports", "one.json"))
        assertEquals(setOf("one.json"), names(calling, "reports"))
    }

    @Test fun aDirectoryThatCannotBeMadeIsAFailure() {
        val blocked = File(root, "a-file").apply { writeText("x") }
        val vault = DirectoryFileVault { File(blocked, "inside") }
        assertEquals("IOException", assertIs<FilesResult.Failed>(vault.write(calling, "reports", "one.json", "text")).error)
        // Nothing can be there, so reading, listing, deleting and clearing find nothing and don't fail.
        assertNull(assertIs<FilesResult.Done<String?>>(vault.read(calling, "reports", "one.json")).value)
        assertTrue(assertIs<FilesResult.Done<Set<String>>>(vault.names(calling, "reports")).value.isEmpty())
        assertIs<FilesResult.Done<Unit>>(vault.delete(calling, "reports", "one.json"))
        assertIs<FilesResult.Done<Unit>>(vault.clear(calling, "reports"))
    }

    /** `File.delete` answers false without throwing. A file that's still there mustn't be reported as deleted. */
    @Test fun aFileThatCannotBeDeletedIsNotReportedDeletedOrCleared() {
        // A directory with something in it, where the file would be: it can't be deleted as a file is.
        val blocker = File(folder(calling, "reports"), "one.json").apply { mkdirs() }
        File(blocker, "kept").writeText("x")
        assertEquals("IOException", assertIs<FilesResult.Failed>(vault.delete(calling, "reports", "one.json")).error)
        assertIs<FilesResult.Failed>(vault.clear(calling, "reports"))
        assertTrue(blocker.exists())
    }

    @Test fun beforeCoreHasStartedThereIsNowhereToKeepFiles() {
        val notStarted = DirectoryFileVault { null }
        assertEquals(FilesResult.NotStarted, notStarted.read(calling, "reports", "one.json"))
        assertEquals(FilesResult.NotStarted, notStarted.write(calling, "reports", "one.json", "text"))
        assertEquals(FilesResult.NotStarted, notStarted.delete(calling, "reports", "one.json"))
        assertEquals(FilesResult.NotStarted, notStarted.names(calling, "reports"))
        assertEquals(FilesResult.NotStarted, notStarted.clear(calling, "reports"))
    }
}

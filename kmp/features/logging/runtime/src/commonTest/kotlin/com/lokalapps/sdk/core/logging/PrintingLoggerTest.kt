package com.lokalapps.sdk.core.logging

import kotlin.test.*

class PrintingLoggerTest {
    private data class Printed(val level: LogLevel, val tag: String, val message: String, val throwable: Throwable?)
    private val printed = mutableListOf<Printed>()
    private val logger = PrintingLogger { level, tag, message, throwable -> printed += Printed(level, tag, message, throwable) }

    @Test fun aDebugBuildPrintsEveryLevelUnderCoresTagOrTheCallers() {
        val failure = IllegalStateException("failure")
        logger.debugBuild = true
        logger.d { "debug" }
        logger.i { "info" }
        logger.w { "warn" }
        logger.e(failure, "checkout") { "error" }
        logger.e { "untagged" }
        logger.d("setup") { "tagged debug" }
        logger.i(tag = "setup") { "tagged info" }
        logger.w("setup") { "tagged warn" }
        assertEquals(
            listOf(
                Printed(LogLevel.DEBUG, "Lokal", "debug", null),
                Printed(LogLevel.INFO, "Lokal", "info", null),
                Printed(LogLevel.WARN, "Lokal", "warn", null),
                Printed(LogLevel.ERROR, "checkout", "error", failure),
                Printed(LogLevel.ERROR, "Lokal", "untagged", null),
                Printed(LogLevel.DEBUG, "setup", "tagged debug", null),
                Printed(LogLevel.INFO, "setup", "tagged info", null),
                Printed(LogLevel.WARN, "setup", "tagged warn", null),
            ),
            printed,
        )
    }

    @Test fun aReleaseBuildPrintsOnlyForcedLinesAndBuildsNoOtherMessage() {
        var evaluations = 0
        logger.debugBuild = false
        logger.d { evaluations++; "debug" }
        logger.e(IllegalStateException("failure")) { evaluations++; "error" }
        logger.nonFatal(IllegalStateException("failure")) { evaluations++; "non-fatal" }
        logger.i(forceLog = true) { "forced" }
        assertEquals(listOf(Printed(LogLevel.INFO, "Lokal", "forced", null)), printed)
        assertEquals(0, evaluations)
    }

    @Test fun aNonFatalGoesToTheReporterInEveryBuildAndIsPrintedInADebugOne() {
        val failure: Throwable = IllegalStateException("failure")
        val reported = mutableListOf<Triple<Throwable, Map<String, String>, String>>()
        logger.nonFatalReporter = { throwable, extras, message -> reported += Triple(throwable, extras, message) }
        logger.debugBuild = false
        logger.nonFatal(failure, mapOf("call_id" to "c-1")) { "lost" }
        assertTrue(printed.isEmpty())
        logger.debugBuild = true
        logger.nonFatal(failure, mapOf("call_id" to "c-1")) { "lost" }
        assertEquals(listOf(Printed(LogLevel.ERROR, "Lokal", "lost {call_id=c-1}", failure)), printed)
        assertEquals(List(2) { Triple(failure, mapOf("call_id" to "c-1"), "lost") }, reported)
    }

    @Test fun aLongLineIsCutAtLineEndsWhereItCan() {
        assertEquals(listOf("short"), logChunks("short", 10))
        assertEquals(listOf("first line", "second\nthird"), logChunks("first line\nsecond\nthird", 12))
        assertEquals(listOf("first line", "second", "third"), logChunks("first line\nsecond\nthird", 10))
        assertEquals(listOf("abcdefgh", "ij"), logChunks("abcdefghij", 8))
        assertEquals(listOf("abcd", "efgh"), logChunks("abcd\nefgh", 4))
        assertEquals(listOf(""), logChunks("", 8))
        val text = (1..200).joinToString("\n") { "at com.example.Frame$it.run(Frame.kt:$it)" }
        val chunks = logChunks(text, 1_000)
        assertTrue(chunks.all { it.length <= 1_000 })
        assertEquals(text, chunks.joinToString("\n"))
    }

    @Test fun aLongLineIsCutByItsBytesAndNeverInsideACharacter() {
        val tamil = "தமிழ்".repeat(40)
        val chunks = logChunks(tamil, 100)
        assertTrue(chunks.all { it.encodeToByteArray().size <= 100 }, "every piece fits: ${chunks.map { it.encodeToByteArray().size }}")
        assertEquals(tamil, chunks.joinToString(""))
        assertEquals(List(5) { "😀" }, logChunks("😀".repeat(5), 6))
    }
}

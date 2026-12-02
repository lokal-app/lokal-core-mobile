package com.lokalapps.sdk.core.logging

import kotlin.test.*

@OptIn(CompilerLoggingApi::class)
class LogListenerTest {
    private data class Line(val level: LogLevel, val tag: String?, val message: String, val throwable: Throwable?)
    private val lines = mutableListOf<Line>()
    private val listener = LogListener { level, tag, message, throwable -> lines += Line(level, tag, message, throwable) }

    @BeforeTest fun silence() = Log.setLogger(null)
    @AfterTest fun reset() {
        Log.removeListener(listener)
        Log.setLogger(Log.defaultLogger)
    }

    @Test fun aTapGetsEveryLevelWithItsTagAndThrowableEvenWithoutALogger() {
        val failure = IllegalStateException("failure")
        Log.addListener(listener)
        Log.d { "debug" }
        Log.i { "info" }
        Log.w { "warn" }
        Log.e(failure, "checkout") { "error" }
        Log.iFromSdk("com.example.paymentsdk", "payment", ":shared") { "from an SDK" }
        assertEquals(
            listOf(
                Line(LogLevel.DEBUG, null, "debug", null),
                Line(LogLevel.INFO, null, "info", null),
                Line(LogLevel.WARN, null, "warn", null),
                Line(LogLevel.ERROR, "checkout", "error", failure),
                Line(LogLevel.INFO, null, "[payment] from an SDK", null),
            ),
            lines,
        )
    }

    @Test fun aTapGetsALineItsLoggerFiltersAndTheMessageIsBuiltOnce() {
        var evaluations = 0
        val printed = mutableListOf<String>()
        Log.setLogger(object : FilteringTestLogger() {
            override fun i(tag: String?, forceLog: Boolean, message: () -> String) { printed += message(); printed += message() }
        })
        Log.addListener(listener)
        Log.d { evaluations++; "filtered" }
        Log.i { evaluations++; "printed" }
        assertEquals(listOf("filtered", "printed"), lines.map { it.message })
        assertEquals(listOf("printed", "printed"), printed)
        assertEquals(2, evaluations)
    }

    @Test fun aNonFatalReachesATapAsAnErrorWithItsExtras() {
        val failure = IllegalStateException("failure")
        Log.addListener(listener)
        Log.nonFatal(failure, mapOf("call_id" to "c-1")) { "lost" }
        Log.unexpectedFromSdk("com.example.callingsdk", "calling", ":core", "no_cause") { "nothing threw" }
        assertEquals(Line(LogLevel.ERROR, null, "lost {call_id=c-1}", failure), lines[0])
        assertEquals("[calling] nothing threw {event=no_cause, sdk=com.example.callingsdk, sdkNickname=calling, sdkModule=:core}", lines[1].message)
        assertTrue(lines[1].throwable is UnexpectedState)
    }

    @Test fun aTapThatThrowsCostsNeitherTheOtherTapsNorTheLogger() {
        val printed = mutableListOf<String>()
        Log.setLogger(object : FilteringTestLogger() {
            override fun w(tag: String?, forceLog: Boolean, message: () -> String) { printed += message() }
        })
        val broken = LogListener { _, _, _, _ -> error("listener failure") }
        Log.addListener(broken)
        Log.addListener(listener)
        try {
            Log.w { "still logged" }
        } finally {
            Log.removeListener(broken)
        }
        assertEquals(listOf("still logged"), lines.map { it.message })
        assertEquals(listOf("still logged"), printed)
    }

    @Test fun aTapIsAddedOnceAndGetsNothingOnceRemoved() {
        Log.addListener(listener)
        Log.addListener(listener)
        Log.i { "once" }
        Log.removeListener(listener)
        var evaluations = 0
        Log.i { evaluations++; "after" }
        assertEquals(listOf("once"), lines.map { it.message })
        assertEquals(0, evaluations)
    }
}

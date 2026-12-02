package com.lokalapps.sdk.core.logging

import kotlin.test.*

@OptIn(CompilerLoggingApi::class)
class LogTest {
    @AfterTest fun reset() {
        Log.setLogger(Log.defaultLogger)
        Log.setAppLinesPrinted(true)
        Log.setNonFatalReporter(null)
    }

    @Test fun coresOwnLoggerIsInstalledUntilTheHostReplacesIt() {
        assertSame(Log.defaultLogger, Log.currentLogger)
        val logger = FilteringTestLogger()
        Log.setLogger(logger)
        assertSame(logger, Log.currentLogger)
    }

    /** A tag is the caller's own label on any level, from the app or an SDK, and reaches the logger and the listeners as given. */
    @Test fun aTagReachesTheLoggerAndTheListenersOnEveryLevel() {
        val logged = mutableListOf<String>()
        val heard = mutableListOf<String>()
        Log.setLogger(object : LokalLogger {
            override fun d(tag: String?, forceLog: Boolean, message: () -> String) { logged += "d $tag ${message()}" }
            override fun i(tag: String?, forceLog: Boolean, message: () -> String) { logged += "i $tag ${message()}" }
            override fun w(tag: String?, forceLog: Boolean, message: () -> String) { logged += "w $tag ${message()}" }
            override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) { logged += "e $tag ${message()}" }
            override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) = Unit
        })
        val listener = LogListener { level, tag, message, _ -> heard += "$level $tag $message" }
        Log.addListener(listener)
        try {
            Log.d(tag = "setup") { "one" }
            Log.i("setup") { "two" }
            Log.w(tag = "setup", forceLog = true) { "three" }
            Log.e(tag = "setup") { "four" }
            Log.i { "untagged" }
            Log.dFromSdk("com.example.sdk", "example", ":core", tag = "sdk") { "five" }
            Log.iFromSdk("com.example.sdk", "example", ":core", "sdk") { "six" }
            Log.wFromSdk("com.example.sdk", "example", ":core", tag = "sdk") { "seven" }
        } finally {
            Log.removeListener(listener)
        }
        assertEquals(
            listOf("d setup one", "i setup two", "w setup three", "e setup four", "i null untagged",
                "d sdk [example] five", "i sdk [example] six", "w sdk [example] seven"),
            logged,
        )
        assertEquals(
            listOf("DEBUG setup one", "INFO setup two", "WARN setup three", "ERROR setup four", "INFO null untagged",
                "DEBUG sdk [example] five", "INFO sdk [example] six", "WARN sdk [example] seven"),
            heard,
        )
    }

    @Test fun formatsMessagesButPreservesTagsAndArguments() {
        val error = IllegalStateException("failure")
        val received = mutableListOf<String>()
        Log.setLogger(object : FilteringTestLogger() {
            override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) {
                assertSame(error, throwable); assertEquals("checkout", tag); assertTrue(forceLog)
                received += message()
            }
        })
        Log.eFromSdk("com.example.paymentsdk", "payment", ":shared", error, "checkout", true) { "failed" }
        assertEquals(listOf("[payment] failed"), received)
    }

    @Test fun unregisteredFilteredAndClearedLogsDoNotEvaluateMessages() {
        Log.setLogger(null)
        assertNull(Log.currentLogger)
        var evaluations = 0
        val message = { evaluations++; "message" }
        val failure = IllegalStateException("failure")
        fun logEveryLevel() {
            Log.d(forceLog = true, message = message)
            Log.i(forceLog = true, message = message)
            Log.w(forceLog = true, message = message)
            Log.e(forceLog = true, message = message)
            Log.nonFatal(failure, message = message)
            Log.dFromSdk("com.example.sdk", "example", ":core", forceLog = true, message = message)
            Log.iFromSdk("com.example.sdk", "example", ":core", forceLog = true, message = message)
            Log.wFromSdk("com.example.sdk", "example", ":core", forceLog = true, message = message)
            Log.eFromSdk("com.example.sdk", "example", ":core", forceLog = true, message = message)
            Log.nonFatalFromSdk("com.example.sdk", "example", ":core", failure, message = message)
        }
        logEveryLevel()
        val logger = FilteringTestLogger()
        Log.setLogger(logger)
        assertSame(logger, Log.currentLogger)
        logEveryLevel()
        Log.setLogger(null)
        assertNull(Log.currentLogger)
        logEveryLevel()
        assertEquals(0, evaluations)
    }

    @Test fun appCallsAndDisabledSdkCallsHaveNoPrefix() {
        val received = mutableListOf<String>()
        Log.setLogger(object : FilteringTestLogger() {
            override fun i(tag: String?, forceLog: Boolean, message: () -> String) { received += message() }
        })
        Log.i { "app" }
        Log.iFromSdk("", "", ":core") { "sdk" }
        assertEquals(listOf("app", "sdk"), received)
    }

    @Test fun nonFatalIncludesOptionalMetadataAndDisabledDoesNotAddIt() {
        val received = mutableListOf<Map<String, String>>()
        Log.setLogger(object : FilteringTestLogger() {
            override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) { received += extras }
        })
        val error = IllegalStateException("failure")
        Log.nonFatalFromSdk("com.example.paymentsdk", "payment", ":shared", error, mapOf("sdk" to "wrong", "detail" to "kept")) { "failure" }
        Log.nonFatalFromSdk("", "", ":shared", error, mapOf("detail" to "kept")) { "failure" }
        assertEquals(mapOf("sdk" to "com.example.paymentsdk", "sdkNickname" to "payment", "sdkModule" to ":shared", "detail" to "kept"), received[0])
        assertEquals(mapOf("detail" to "kept"), received[1])
    }

    @Test fun unexpectedReportsANonFatalWithItsEventKeysAndSdk() {
        val received = mutableListOf<Triple<Throwable, Map<String, String>, String>>()
        Log.setLogger(object : FilteringTestLogger() {
            override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) {
                received += Triple(throwable, extras, message())
            }
        })
        val cause = IllegalStateException("cause")
        Log.unexpectedFromSdk("com.example.callingsdk", "calling", ":core", "call_lost", mapOf("call_id" to "c-1"), cause) { "lost" }
        Log.unexpectedFromSdk("com.example.callingsdk", "calling", ":core", "no_cause") { "nothing threw" }
        assertSame(cause, received[0].first)
        assertEquals(mapOf("event" to "call_lost", "call_id" to "c-1", "sdk" to "com.example.callingsdk", "sdkNickname" to "calling", "sdkModule" to ":core"), received[0].second)
        assertEquals("[calling] lost", received[0].third)
        val standIn = received[1].first
        assertTrue(standIn is UnexpectedState)
        assertEquals("nothing threw", standIn.message)
    }

    /** CORE-101: a message that throws mustn't break the SDK operation that reported it. */
    @Test fun anUnexpectedMessageThatThrowsIsContainedAndUnevaluatedWithoutALogger() {
        var evaluations = 0
        val throwing = { evaluations++; error("message failed") }
        Log.setLogger(null)
        Log.unexpected("event", message = throwing)
        assertEquals(0, evaluations)
        Log.setLogger(FilteringTestLogger())
        Log.unexpected("event", message = throwing)
        Log.unexpectedFromSdk("com.example.sdk", "example", ":core", "event", message = throwing)
        assertEquals(2, evaluations)
    }

    @Test fun unprintedAppLinesSkipTheLoggerUnbuiltAndSdkLinesStillReachIt() {
        val received = mutableListOf<String>()
        Log.setLogger(object : FilteringTestLogger() {
            override fun d(tag: String?, forceLog: Boolean, message: () -> String) { received += message() }
            override fun i(tag: String?, forceLog: Boolean, message: () -> String) { received += message() }
            override fun w(tag: String?, forceLog: Boolean, message: () -> String) { received += message() }
            override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) { received += message() }
        })
        Log.setAppLinesPrinted(false)
        var evaluations = 0
        val message = { evaluations++; "app" }
        Log.d(forceLog = true, message = message)
        Log.i(forceLog = true, message = message)
        Log.w(forceLog = true, message = message)
        Log.e(IllegalStateException("failure"), forceLog = true, message = message)
        Log.iFromSdk("com.example.callingsdk", "calling", ":core") { "sdk" }
        Log.iFromSdk("", "", ":core") { "sdk without an identifier" }
        assertEquals(listOf("[calling] sdk", "sdk without an identifier"), received)
        assertEquals(0, evaluations)
        Log.setAppLinesPrinted(true)
        Log.i(message = message)
        assertEquals(listOf("[calling] sdk", "sdk without an identifier", "app"), received)
    }

    @Test fun unprintedAppLinesStillReachAListener() {
        val heard = mutableListOf<String>()
        val listener = LogListener { level, _, message, _ -> heard += "$level $message" }
        Log.setAppLinesPrinted(false)
        Log.addListener(listener)
        try {
            Log.i { "info" }
            Log.e(IllegalStateException("failure")) { "error" }
        } finally {
            Log.removeListener(listener)
        }
        assertEquals(listOf("INFO info", "ERROR error"), heard)
    }

    @Test fun anUnprintedAppNonFatalStillReachesTheReporterAndAHostLogger() {
        val reported = mutableListOf<Pair<Map<String, String>, String>>()
        Log.setNonFatalReporter { _, extras, message -> reported += extras to message }
        Log.setAppLinesPrinted(false)
        val failure = IllegalStateException("failure")
        Log.nonFatal(failure, mapOf("call_id" to "c-1")) { "lost" }
        Log.unexpected("call_lost") { "nothing threw" }
        assertEquals(listOf(mapOf("call_id" to "c-1") to "lost", mapOf("event" to "call_lost") to "nothing threw"), reported)

        val received = mutableListOf<String>()
        Log.setLogger(object : FilteringTestLogger() {
            override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) { received += message() }
        })
        Log.nonFatal(failure) { "to the host" }
        assertEquals(listOf("to the host"), received)
    }

    @Test fun oneRegistrationServesMultipleSdkIdentitiesAndExceptionsAreContained() {
        val received = mutableListOf<String>()
        Log.setLogger(object : FilteringTestLogger() {
            override fun w(tag: String?, forceLog: Boolean, message: () -> String) { received += message(); error("host failure") }
        })
        Log.wFromSdk("com.example.paymentsdk", "payment", ":shared") { "first" }
        Log.wFromSdk("com.example.callingsdk", "calling", ":core") { "second" }
        assertEquals(listOf("[payment] first", "[calling] second"), received)
    }
}

/** Test-only filtering logger; unused levels deliberately leave messages unevaluated. */
internal open class FilteringTestLogger : LokalLogger {
    override fun d(tag: String?, forceLog: Boolean, message: () -> String) {}
    override fun i(tag: String?, forceLog: Boolean, message: () -> String) {}
    override fun w(tag: String?, forceLog: Boolean, message: () -> String) {}
    override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) {}
    override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) {}
}

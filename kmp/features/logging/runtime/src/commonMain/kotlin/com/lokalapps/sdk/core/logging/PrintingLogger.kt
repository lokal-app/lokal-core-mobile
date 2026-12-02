package com.lokalapps.sdk.core.logging

import kotlin.concurrent.Volatile

/**
 * Core's own logger, so an app needs none of its own: Logcat on Android, the unified log on iOS. It prints every line
 * in a debug build and only forced lines otherwise, and leaves an unprinted message unevaluated.
 */
internal class PrintingLogger(
    private val print: (level: LogLevel, tag: String, message: String, throwable: Throwable?) -> Unit = ::platformPrint,
) : LokalLogger {
    @Volatile var debugBuild: Boolean = platformIsDebugBinary()
    @Volatile var nonFatalReporter: ((Throwable, Map<String, String>, String) -> Unit)? = null

    override fun d(tag: String?, forceLog: Boolean, message: () -> String) = write(LogLevel.DEBUG, tag, null, forceLog, message)
    override fun i(tag: String?, forceLog: Boolean, message: () -> String) = write(LogLevel.INFO, tag, null, forceLog, message)
    override fun w(tag: String?, forceLog: Boolean, message: () -> String) = write(LogLevel.WARN, tag, null, forceLog, message)
    override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) =
        write(LogLevel.ERROR, tag, throwable, forceLog, message)

    override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) {
        val reporter = nonFatalReporter
        if (reporter == null && !debugBuild) return
        val text = message()
        if (debugBuild) print(LogLevel.ERROR, DEFAULT_TAG, withExtras(text, extras), throwable)
        reporter?.invoke(throwable, extras, text)
    }

    /** A non-fatal to the reporter alone, unprinted and, without a reporter, unbuilt. */
    fun report(throwable: Throwable, extras: Map<String, String>, message: () -> String) {
        nonFatalReporter?.invoke(throwable, extras, message())
    }

    private fun write(level: LogLevel, tag: String?, throwable: Throwable?, forceLog: Boolean, message: () -> String) {
        if (debugBuild || forceLog) print(level, tag ?: DEFAULT_TAG, message(), throwable)
    }

    private companion object {
        const val DEFAULT_TAG = "Lokal"
    }
}

/** A non-fatal's line as [PrintingLogger] prints it and a [LogListener] gets it. */
internal fun withExtras(text: String, extras: Map<String, String>): String = if (extras.isEmpty()) text else "$text $extras"

/**
 * [text] in pieces of at most [maxBytes] bytes of UTF-8, cut at line ends where it can: Logcat and the unified log both
 * cut a longer entry short, which loses the end of a stack trace or a response body. Bytes, not characters: Tamil or
 * Gujarati takes three a character. A surrogate pair is never split.
 */
internal fun logChunks(text: String, maxBytes: Int): List<String> {
    val chunks = ArrayList<String>()
    var start = 0
    while (start < text.length) {
        var end = start
        var bytes = 0
        var lineEnd = -1
        while (end < text.length) {
            val c = text[end]
            val pair = c.isHighSurrogate() && end + 1 < text.length && text[end + 1].isLowSurrogate()
            val size = when {
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                pair -> 4
                else -> 3
            }
            if (bytes + size > maxBytes && end > start) break
            if (c == '\n') lineEnd = end
            bytes += size
            end += if (pair) 2 else 1
        }
        if (end < text.length && text[end] != '\n' && lineEnd > start) end = lineEnd
        chunks += text.substring(start, end)
        start = if (end < text.length && text[end] == '\n') end + 1 else end
    }
    return chunks.ifEmpty { listOf(text) }
}

/** Writes one line, and [throwable]'s stack trace after it, to the platform's log. */
internal expect fun platformPrint(level: LogLevel, tag: String, message: String, throwable: Throwable?)

/** Whether the binary itself says it is a debug build. Android's doesn't: Core's startup hook reads the app's manifest. */
internal expect fun platformIsDebugBinary(): Boolean

/** The listeners, replaced as a whole on each change, so a log call reads them without a lock. */
internal expect class ListenerList() {
    val all: List<LogListener>
    fun add(listener: LogListener)
    fun remove(listener: LogListener)
}

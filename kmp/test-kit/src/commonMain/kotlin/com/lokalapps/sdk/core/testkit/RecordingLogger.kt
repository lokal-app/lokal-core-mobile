package com.lokalapps.sdk.core.testkit

import com.lokalapps.sdk.core.logging.LokalLogger

/**
 * A [LokalLogger] that records everything it receives, so tests can check an SDK's logs.
 * Install it with [runSdkTest], or with `Log.setLogger` directly.
 *
 * Not thread-safe: tests are expected to log from one thread, as [runSdkTest] does.
 */
class RecordingLogger : LokalLogger {
    enum class Level { DEBUG, INFO, WARN, ERROR, NON_FATAL }

    /** One recorded call. [message] is the evaluated message, including any SDK prefix. */
    data class Entry(
        val level: Level,
        val message: String,
        val throwable: Throwable? = null,
        val tag: String? = null,
        val extras: Map<String, String> = emptyMap(),
    )

    private val recorded = mutableListOf<Entry>()

    /** Everything recorded so far, oldest first. */
    val entries: List<Entry> get() = recorded.toList()

    /** The messages recorded at [level], oldest first. */
    fun messages(level: Level): List<String> = recorded.filter { it.level == level }.map { it.message }

    fun clear() = recorded.clear()

    override fun d(tag: String?, forceLog: Boolean, message: () -> String) { recorded += Entry(Level.DEBUG, message(), tag = tag) }
    override fun i(tag: String?, forceLog: Boolean, message: () -> String) { recorded += Entry(Level.INFO, message(), tag = tag) }
    override fun w(tag: String?, forceLog: Boolean, message: () -> String) { recorded += Entry(Level.WARN, message(), tag = tag) }
    override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) {
        recorded += Entry(Level.ERROR, message(), throwable, tag)
    }
    override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) {
        recorded += Entry(Level.NON_FATAL, message(), throwable, extras = extras)
    }
}

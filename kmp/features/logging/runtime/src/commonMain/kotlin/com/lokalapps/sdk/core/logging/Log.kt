@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.lokalapps.sdk.core.logging

import kotlin.concurrent.Volatile

/**
 * One destination for every SDK sharing this Core runtime, and a ready logger for the app's own lines: with no setup it
 * prints through [defaultLogger]. The producer compiler plugin decorates direct calls at compilation time.
 * Uninstrumented app calls have no SDK prefix. On iOS, SDKs must share one umbrella framework to share this object.
 */
@OptIn(CompilerLoggingApi::class)
object Log : LokalLogger {
    private val printer = PrintingLogger()
    @Volatile private var installedLogger: LokalLogger? = printer
    private val listeners = ListenerList()
    @Volatile private var appLinesPrinted = true

    /**
     * Core's own logger, installed until [setLogger] replaces it: Logcat on Android, the unified log on iOS. It prints
     * every line in a debug build and only forced lines otherwise.
     */
    val defaultLogger: LokalLogger get() = printer

    /** The installed logger: [defaultLogger] until the host installs its own, or null while logging is disabled. */
    val currentLogger: LokalLogger? get() = installedLogger

    /** Replaces [defaultLogger] for all SDKs. Null disables logging. In-flight callbacks may still finish. */
    fun setLogger(logger: LokalLogger?) { installedLogger = logger }

    /**
     * Whether [defaultLogger] prints every line. Core sets it itself: its startup hook reads the app's debuggable flag
     * on Android, and iOS reads the binary. Call it only to override that, after Core has started.
     */
    fun setDebugBuild(debug: Boolean) { printer.debugBuild = debug }

    /**
     * Where [defaultLogger] reports non-fatals, in every build, such as the app's crash reporter. Without one it only
     * prints them in a debug build. A logger installed with [setLogger] reports its own.
     */
    fun setNonFatalReporter(reporter: ((throwable: Throwable, extras: Map<String, String>, message: String) -> Unit)?) {
        printer.nonFatalReporter = reporter
    }

    /**
     * Whether the app's own lines, the ones no SDK logged, reach the installed logger: true until the host says
     * otherwise. With false they go to the listeners only, errors too, so a tool that collects logs still shows them
     * and Logcat or the unified log doesn't; without a listener they are dropped unbuilt. A non-fatal still reaches
     * the reporter. SDK lines print as before, those of an SDK built with its identifier disabled too.
     */
    fun setAppLinesPrinted(printed: Boolean) { appLinesPrinted = printed }

    /** [listener] gets every line from now on; see [LogListener]. Adding the same one twice adds it once. */
    fun addListener(listener: LogListener) = listeners.add(listener)

    fun removeListener(listener: LogListener) = listeners.remove(listener)

    // The app's own lines: an SDK's calls to these are compiled into the FromSdk ones below, whatever its identifier.
    override fun d(tag: String?, forceLog: Boolean, message: () -> String) =
        dispatch(LogLevel.DEBUG, "", tag, logger = lineLogger(true), message = message) { logger, text -> logger.d(tag, forceLog, text) }
    override fun i(tag: String?, forceLog: Boolean, message: () -> String) =
        dispatch(LogLevel.INFO, "", tag, logger = lineLogger(true), message = message) { logger, text -> logger.i(tag, forceLog, text) }
    override fun w(tag: String?, forceLog: Boolean, message: () -> String) =
        dispatch(LogLevel.WARN, "", tag, logger = lineLogger(true), message = message) { logger, text -> logger.w(tag, forceLog, text) }
    override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) =
        dispatch(LogLevel.ERROR, "", tag, throwable, logger = lineLogger(true), message = message) { logger, text ->
            logger.e(throwable, tag, forceLog, text)
        }
    override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) =
        nonFatalLine(true, "", "", "", throwable, extras, message)

    /**
     * Reports something that shouldn't happen to the app's crash reporter, as a non-fatal with keys to debug it later.
     * [event] is a stable snake_case name for grouping, [keys] the details (snake_case too, such as `call_id`), and
     * [throwable] the exception, if there is one; without one, an [UnexpectedState] with the message stands in. Expected
     * trouble, such as a network drop or a refused permission, stays an ordinary log line.
     */
    fun unexpected(event: String, keys: Map<String, String> = emptyMap(), throwable: Throwable? = null, message: () -> String) =
        unexpectedLine(true, "", "", "", event, keys, throwable, message)

    // Public binary entry points used by compiled SDKs; application code uses d/i/w/e/nonFatal/unexpected.
    @CompilerLoggingApi
    fun dFromSdk(sdkId: String, nickname: String, module: String, tag: String? = null, forceLog: Boolean = false,
                 message: () -> String) =
        dispatch(LogLevel.DEBUG, nickname, tag, logger = lineLogger(false), message = message) { logger, text -> logger.d(tag, forceLog, text) }
    @CompilerLoggingApi
    fun iFromSdk(sdkId: String, nickname: String, module: String, tag: String? = null, forceLog: Boolean = false,
                 message: () -> String) =
        dispatch(LogLevel.INFO, nickname, tag, logger = lineLogger(false), message = message) { logger, text -> logger.i(tag, forceLog, text) }
    @CompilerLoggingApi
    fun wFromSdk(sdkId: String, nickname: String, module: String, tag: String? = null, forceLog: Boolean = false,
                 message: () -> String) =
        dispatch(LogLevel.WARN, nickname, tag, logger = lineLogger(false), message = message) { logger, text -> logger.w(tag, forceLog, text) }
    @CompilerLoggingApi
    fun eFromSdk(sdkId: String, nickname: String, module: String, throwable: Throwable? = null, tag: String? = null,
                 forceLog: Boolean = false, message: () -> String) =
        dispatch(LogLevel.ERROR, nickname, tag, throwable, logger = lineLogger(false), message = message) { logger, text ->
            logger.e(throwable, tag, forceLog, text)
        }
    @CompilerLoggingApi
    fun nonFatalFromSdk(sdkId: String, nickname: String, module: String, throwable: Throwable,
                        extras: Map<String, String> = emptyMap(), message: () -> String) =
        nonFatalLine(false, sdkId, nickname, module, throwable, extras, message)

    @CompilerLoggingApi
    fun unexpectedFromSdk(sdkId: String, nickname: String, module: String, event: String, keys: Map<String, String> = emptyMap(),
                          throwable: Throwable? = null, message: () -> String) =
        unexpectedLine(false, sdkId, nickname, module, event, keys, throwable, message)

    private fun nonFatalLine(fromApp: Boolean, sdkId: String, nickname: String, module: String, throwable: Throwable,
                             extras: Map<String, String>, message: () -> String) {
        val allExtras = sdkExtras(sdkId, nickname, module, extras)
        dispatch(LogLevel.ERROR, nickname, null, throwable, allExtras, installedLogger, message) { logger, text ->
            report(fromApp, logger, throwable, allExtras, text)
        }
    }

    // The message is built inside the try, as dispatch does for the other levels, so one that throws is contained.
    private fun unexpectedLine(fromApp: Boolean, sdkId: String, nickname: String, module: String, event: String,
                               keys: Map<String, String>, throwable: Throwable?, message: () -> String) {
        if (installedLogger == null && listeners.all.isEmpty()) return
        try {
            val text = message()
            val extras = sdkExtras(sdkId, nickname, module, mapOf("event" to event) + keys)
            val error = throwable ?: UnexpectedState(text)
            dispatch(LogLevel.ERROR, nickname, null, error, extras, installedLogger, { text }) { logger, line ->
                report(fromApp, logger, error, extras, line)
            }
        } catch (_: Exception) { /* Diagnostics must not abort SDK operations. */ }
    }

    private fun sdkExtras(sdkId: String, nickname: String, module: String, extras: Map<String, String>): Map<String, String> =
        if (sdkId.isEmpty()) extras else extras + mapOf("sdk" to sdkId, "sdkNickname" to nickname, "sdkModule" to module)

    /** The logger for a `d`, `i`, `w` or `e` line: none for one of the app's own while those aren't printed. */
    private fun lineLogger(fromApp: Boolean): LokalLogger? = if (fromApp && !appLinesPrinted) null else installedLogger

    /** A non-fatal to [logger]. One of the app's own that isn't printed is still reported: Core's logger skips its line. */
    private fun report(fromApp: Boolean, logger: LokalLogger, throwable: Throwable, extras: Map<String, String>, message: () -> String) {
        if (fromApp && !appLinesPrinted && logger === printer) printer.report(throwable, extras, message)
        else logger.nonFatal(throwable, extras, message)
    }

    private fun decorated(nickname: String, message: () -> String): () -> String =
        if (nickname.isEmpty()) message else { { "[$nickname] ${message()}" } }

    /**
     * Hands one line to the listeners and to [logger], the installed one unless the line skips it. Without listeners the logger gets the message unbuilt, so one
     * that filters the line never builds it; with listeners it is built once and shared.
     */
    private inline fun dispatch(level: LogLevel, nickname: String, tag: String? = null, throwable: Throwable? = null,
                                extras: Map<String, String> = emptyMap(), logger: LokalLogger?, noinline message: () -> String,
                                toLogger: (LokalLogger, () -> String) -> Unit) {
        val listening = listeners.all
        if (logger == null && listening.isEmpty()) return
        try {
            if (listening.isEmpty()) {
                logger?.let { toLogger(it, decorated(nickname, message)) }
                return
            }
            val text = decorated(nickname, message)()
            val line = withExtras(text, extras)
            for (listener in listening) {
                try { listener.onLog(level, tag, line, throwable) } catch (_: Exception) { /* A listener must not cost the app its log line. */ }
            }
            logger?.let { toLogger(it) { text } }
        } catch (_: Exception) { /* Diagnostics must not abort SDK operations. */ }
    }
}

/** Something that shouldn't happen but threw nothing: it stands in as [Log.unexpected]'s exception. */
class UnexpectedState(message: String) : IllegalStateException(message)

/** Binary entry points for producer tooling. Not intended for application calls. */
@kotlin.native.HidesFromObjC
@RequiresOptIn(level = RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION)
annotation class CompilerLoggingApi

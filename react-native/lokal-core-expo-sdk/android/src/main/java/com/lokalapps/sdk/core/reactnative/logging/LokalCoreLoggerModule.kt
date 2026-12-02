package com.lokalapps.sdk.core.reactnative.logging

import com.lokalapps.sdk.core.logging.Log
import com.lokalapps.sdk.core.logging.LokalLogger
import expo.modules.kotlin.exception.CodedException
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val CALL_DEBUG = "callD"
private const val CALL_INFO = "callI"
private const val CALL_WARNING = "callW"
private const val CALL_ERROR = "callE"
private const val CALL_NON_FATAL = "callNonFatal"

/** Reaches JS with the code `ERR_UNKNOWN_LOKAL_LOGGER`. */
internal class UnknownLokalLoggerException(handle: String) :
    CodedException("Unknown LokalLogger: $handle. It was destroyed, or made before a reload.")

/**
 * The loggers JS made, by handle. JS keeps only the handle; Core gets the logger itself. Each logger remembers the
 * module that made it: on a reload, Expo may create the next module before it destroys the last one, so a module
 * going away forgets only its own loggers, never the next JS's.
 */
internal object LokalLoggerRegistry {
    private class Entry(val logger: LokalLogger, val owner: Any)

    private val loggers = ConcurrentHashMap<String, Entry>()

    fun add(handle: String, logger: LokalLogger, owner: Any) {
        loggers[handle] = Entry(logger, owner)
    }

    fun get(handle: String): LokalLogger = loggers[handle]?.logger ?: throw UnknownLokalLoggerException(handle)

    fun remove(handle: String): LokalLogger? = loggers.remove(handle)?.logger

    /** Forgets the loggers [owner] made, and gives them. */
    fun removeAll(owner: Any): List<LokalLogger> = loggers.entries
        .filter { it.value.owner === owner }
        .mapNotNull { (handle, entry) -> entry.logger.takeIf { loggers.remove(handle, entry) } }
}

/**
 * Loggers written in JS. Each call Core makes on one becomes an event, tagged with the logger's handle.
 * Messages are built on the calling thread, then sent; events may come from any thread.
 */
class LokalCoreLoggerModule : Module() {
    override fun definition() = ModuleDefinition {
        Name("LokalCoreLogger")
        Events(CALL_DEBUG, CALL_INFO, CALL_WARNING, CALL_ERROR, CALL_NON_FATAL)

        Function("create") {
            val handle = UUID.randomUUID().toString()
            LokalLoggerRegistry.add(handle, JsLogger(handle) { name, body -> sendEvent(name, body) }, this@LokalCoreLoggerModule)
            handle
        }

        Function("destroy") { handle: String ->
            val logger = LokalLoggerRegistry.remove(handle) ?: return@Function
            // Core would keep calling it, so uninstall it too.
            if (Log.currentLogger === logger) Log.setLogger(null)
        }

        // A reload makes a new JS runtime. This module's loggers can't be reached any more, so Core stops calling them.
        // The next JS's loggers stay, even if its module came first.
        OnDestroy {
            val gone = LokalLoggerRegistry.removeAll(this@LokalCoreLoggerModule)
            val current = Log.currentLogger
            if (gone.any { it === current }) Log.setLogger(null)
        }
    }
}

private class JsLogger(
    private val handle: String,
    private val emit: (String, Map<String, Any?>) -> Unit,
) : LokalLogger {
    override fun d(tag: String?, forceLog: Boolean, message: () -> String) = send(CALL_DEBUG, tag, forceLog, message())

    override fun i(tag: String?, forceLog: Boolean, message: () -> String) = send(CALL_INFO, tag, forceLog, message())

    override fun w(tag: String?, forceLog: Boolean, message: () -> String) = send(CALL_WARNING, tag, forceLog, message())

    override fun e(throwable: Throwable?, tag: String?, forceLog: Boolean, message: () -> String) = emit(
        CALL_ERROR,
        mapOf("handle" to handle, "error" to throwable?.toJsError(), "tag" to tag, "forceLog" to forceLog, "message" to message()),
    )

    override fun nonFatal(throwable: Throwable, extras: Map<String, String>, message: () -> String) = emit(
        CALL_NON_FATAL,
        mapOf("handle" to handle, "error" to throwable.toJsError(), "extras" to extras, "message" to message()),
    )

    private fun send(event: String, tag: String?, forceLog: Boolean, message: String) =
        emit(event, mapOf("handle" to handle, "tag" to tag, "forceLog" to forceLog, "message" to message))
}

private fun Throwable.toJsError(): Map<String, String?> = mapOf(
    "type" to this::class.qualifiedName,
    "message" to message,
    "description" to toString(),
    "stack" to stackTraceToString(),
)

package com.lokalapps.sdk.core.logging

internal actual fun platformPrint(level: LogLevel, tag: String, message: String, throwable: Throwable?) {
    val priority = when (level) {
        LogLevel.DEBUG -> android.util.Log.DEBUG
        LogLevel.INFO -> android.util.Log.INFO
        LogLevel.WARN -> android.util.Log.WARN
        LogLevel.ERROR -> android.util.Log.ERROR
    }
    // Not Log.getStackTraceString: it leaves out an UnknownHostException, the one a network bug needs.
    val text = if (throwable == null) message else "$message\n${throwable.stackTraceToString()}"
    for (chunk in logChunks(text, LOGCAT_ENTRY_MAX)) android.util.Log.println(priority, tag, chunk)
}

internal actual fun platformIsDebugBinary(): Boolean = false

internal actual class ListenerList {
    @Volatile private var listeners: List<LogListener> = emptyList()
    actual val all: List<LogListener> get() = listeners

    @Synchronized actual fun add(listener: LogListener) { if (listener !in listeners) listeners = listeners + listener }
    @Synchronized actual fun remove(listener: LogListener) { listeners = listeners - listener }
}

/** Logcat cuts an entry at about 4,068 bytes; this leaves room for the tag. */
private const val LOGCAT_ENTRY_MAX = 4_000

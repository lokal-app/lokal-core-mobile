@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.lokalapps.sdk.core.logging

import com.lokalapps.sdk.core.logging.oslog.lokal_os_log
import kotlin.concurrent.AtomicReference
import kotlin.experimental.ExperimentalNativeApi
import platform.Foundation.NSBundle
import platform.darwin.OS_LOG_TYPE_DEBUG
import platform.darwin.OS_LOG_TYPE_DEFAULT
import platform.darwin.OS_LOG_TYPE_ERROR
import platform.darwin.OS_LOG_TYPE_INFO
import platform.darwin.os_log_create
import platform.darwin.os_log_t

internal actual fun platformPrint(level: LogLevel, tag: String, message: String, throwable: Throwable?) {
    val type = when (level) {
        LogLevel.DEBUG -> OS_LOG_TYPE_DEBUG
        LogLevel.INFO -> OS_LOG_TYPE_INFO
        LogLevel.WARN -> OS_LOG_TYPE_DEFAULT
        LogLevel.ERROR -> OS_LOG_TYPE_ERROR
    }
    val log = osLog(tag)
    val text = if (throwable == null) message else "$message\n${throwable.stackTraceToString()}"
    for (chunk in logChunks(text, OS_LOG_ENTRY_MAX)) lokal_os_log(log, type, chunk)
}

@OptIn(ExperimentalNativeApi::class)
internal actual fun platformIsDebugBinary(): Boolean = Platform.isDebugBinary

internal actual class ListenerList {
    private val listeners = AtomicReference<List<LogListener>>(emptyList())
    actual val all: List<LogListener> get() = listeners.value

    actual fun add(listener: LogListener) {
        while (true) {
            val old = listeners.value
            if (listener in old || listeners.compareAndSet(old, old + listener)) return
        }
    }

    actual fun remove(listener: LogListener) {
        while (true) {
            val old = listeners.value
            if (listeners.compareAndSet(old, old - listener)) return
        }
    }
}

/** The unified log cuts an entry at about 1,020 bytes and ends it with "<…>". */
private const val OS_LOG_ENTRY_MAX = 1_000

/** The app's bundle id as the subsystem and the tag as the category, so Console and Xcode can filter on either. */
private val subsystem: String by lazy { NSBundle.mainBundle.bundleIdentifier ?: "Lokal" }
private val logs = AtomicReference<Map<String, os_log_t>>(emptyMap())

private fun osLog(tag: String): os_log_t {
    logs.value[tag]?.let { return it }
    val created = os_log_create(subsystem, tag)
    while (true) {
        val old = logs.value
        if (logs.compareAndSet(old, old + (tag to created))) return created
    }
}

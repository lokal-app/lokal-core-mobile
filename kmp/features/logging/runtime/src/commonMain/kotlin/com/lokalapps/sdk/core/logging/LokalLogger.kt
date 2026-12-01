package com.lokalapps.sdk.core.logging

/**
 * Host-owned destination for SDK diagnostics. Implementations may filter levels without
 * evaluating [message]. A logger shared by several SDKs must support their calling threads.
 * Implementations must not throw: diagnostics must not interrupt an SDK operation.
 */
interface LokalLogger {
    fun d(forceLog: Boolean = false, message: () -> String)
    fun i(forceLog: Boolean = false, message: () -> String)
    fun w(forceLog: Boolean = false, message: () -> String)
    fun e(err: Throwable? = null, tag: String? = null, forceLog: Boolean = false, message: () -> String)

    /** Reports an anomaly to the host's reporting backend; ordinary errors use [e]. */
    fun nonFatal(throwable: Throwable, extras: Map<String, String> = emptyMap(), message: () -> String)
}

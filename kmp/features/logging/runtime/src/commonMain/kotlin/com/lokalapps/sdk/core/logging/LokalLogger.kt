package com.lokalapps.sdk.core.logging

/**
 * Host-owned destination for SDK diagnostics. Implementations may filter levels without
 * evaluating [message]. A logger shared by several SDKs must support their calling threads.
 * Implementations must not throw: diagnostics must not interrupt an SDK operation.
 *
 * Every level takes an optional `tag`, the caller's own label for the line, such as the part of the SDK it's from,
 * and `forceLog`, which asks for the line to be kept where the app filters its level.
 */
interface LokalLogger {
    fun d(tag: String? = null, forceLog: Boolean = false, message: () -> String)
    fun i(tag: String? = null, forceLog: Boolean = false, message: () -> String)
    fun w(tag: String? = null, forceLog: Boolean = false, message: () -> String)
    fun e(throwable: Throwable? = null, tag: String? = null, forceLog: Boolean = false, message: () -> String)

    /** Reports an anomaly to the host's reporting backend; ordinary errors use [e]. */
    fun nonFatal(throwable: Throwable, extras: Map<String, String> = emptyMap(), message: () -> String)
}

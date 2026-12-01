package com.lokalapps.sdk.core.logging

enum class LogLevel { DEBUG, INFO, WARN, ERROR }

/**
 * Sees every line logged through [Log], in every build, whichever logger is installed and whether or not that logger
 * prints it: a tool that collects logs adds one while it is collecting. [message] is the
 * text the logger gets, SDK prefix included, with a non-fatal's extras at its end; [tag] is the caller's, if it gave
 * one. Called on the logging thread, so it must be quick, and it must not log through [Log] itself.
 */
fun interface LogListener {
    fun onLog(level: LogLevel, tag: String?, message: String, throwable: Throwable?)
}

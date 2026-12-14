package com.lokalapps.sdk.core.reactnative.questions

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

/** Why JS gave no answer: it never set its function, timed out, failed, or went away. Treat it as a failed backend. */
class JsAnswerException(message: String) : Exception(message)

/**
 * One kind of question an SDK's native code asks the app's JS, such as "give me fresh credentials". [key], such as
 * `calling.connectRequest`, names it to JS, where the SDK's TS answers it with `LokalCore.answerQuestions(key, ...)`.
 * Core's module carries the questions and answers, so the SDK's own module needs nothing for them.
 *
 * Native may ask before JS runs (a push started the app) or while it reloads. So [ask] starts React Native if it isn't
 * running (Android), waits for JS to set its function, then for its answer, up to [waitMillis] each time.
 *
 * [onJsFunction] hears whether JS can answer: false when JS removed its function; true when JS set it, and while JS
 * may still set it: when this is made, before JS runs, and when JS went away. So an SDK sets its stand-in providers
 * there, and making its questions at app start is all its setup. Make one per key, for the app's life: a second
 * one for a key throws IllegalStateException.
 *
 * An [optional] question is one an app may leave unanswered, never setting a function for it. Before JS runs, native
 * can't know which app this is, so it hears what JS did last: when this is made and when JS went away, [onJsFunction]
 * gets whether JS had a function for the key when it last set or removed one, which Core keeps across launches (false
 * when JS never did either). A required question, the default, hears true then.
 */
class JsQuestions internal constructor(
    val key: String,
    private val waitMillis: Long,
    private val onJsFunction: (available: Boolean) -> Unit,
    private val emit: (key: String, callId: String, payload: Map<String, Any?>) -> Unit,
    private val startJsIfNeeded: () -> Unit,
    private val optional: Boolean = false,
    private val memory: JsFunctionMemory = JsFunctionMemory.none,
) {
    constructor(key: String, waitMillis: Long = 30_000, optional: Boolean = false, onJsFunction: (available: Boolean) -> Unit = {}) :
        this(key, waitMillis, onJsFunction, JsBridge::emit, JsBridge::startJsIfNeeded, optional, JsBridge.memory)

    // The constructor before [optional], kept as it was: `JsQuestions(key, waitMillis, onJsFunction)` still compiles.
    // No defaults, so `JsQuestions(key)` only matches the one above.
    constructor(key: String, waitMillis: Long, onJsFunction: (available: Boolean) -> Unit) : this(key, waitMillis, false, onJsFunction)

    private val jsHasFunction = MutableStateFlow(false)
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Map<String, Any?>?>>()

    init {
        check(all.putIfAbsent(key, this) == null) { "JsQuestions for $key exist already. Make one per key, for the app's life." }
        onJsFunction(mayAnswer())
    }

    /** What [onJsFunction] hears while JS may still set its function: true, or for an optional question what JS did last. */
    private fun mayAnswer(): Boolean = if (optional) memory.recall(key) else true

    /**
     * Asks JS, with [payload] for the SDK's TS (records and maps are fine). JS's data, or null when JS answered with
     * none. Throws [JsAnswerException] when there's no answer.
     */
    suspend fun ask(payload: Map<String, Any?>): Map<String, Any?>? {
        startJsIfNeeded()
        val callId = UUID.randomUUID().toString()
        try {
            val answer = waitForJs("JS to answer $key questions") { register(callId) }
            emit(key, callId, payload)
            return waitForJs("JS to answer $key question $callId") { answer.await() }
        } finally {
            waiting.remove(callId)
        }
    }

    /**
     * Registers the question once JS has its function. [jsGone] turns the function off before it fails what's waiting,
     * so a question that still sees the function once registered either reaches this JS or is failed by [jsGone] at
     * once: it never waits out its time for a JS that went away. One that no longer sees it waits for the next JS.
     */
    private suspend fun register(callId: String): CompletableDeferred<Map<String, Any?>?> {
        while (true) {
            jsHasFunction.first { it }
            val answer = CompletableDeferred<Map<String, Any?>?>()
            waiting[callId] = answer
            if (jsHasFunction.value) return answer
            waiting.remove(callId, answer)
        }
    }

    internal fun setJsHasFunction(set: Boolean) {
        if (optional) memory.remember(key, set)
        jsHasFunction.value = set
        onJsFunction(set)
    }

    /** JS's answer. False when the question isn't waiting any more: it timed out, or JS answered twice. */
    internal fun resolve(callId: String, data: Map<String, Any?>?): Boolean = waiting.remove(callId)?.complete(data) ?: false

    internal fun reject(callId: String, message: String): Boolean =
        waiting.remove(callId)?.completeExceptionally(JsAnswerException("JS couldn't answer $key: $message")) ?: false

    /** JS went away: fails every question JS was asked, and waits for the next JS's function. */
    internal fun jsGone() {
        jsHasFunction.value = false
        waiting.keys.toList().forEach { callId ->
            waiting.remove(callId)?.completeExceptionally(JsAnswerException("JS went away before it answered $key."))
        }
        onJsFunction(mayAnswer())
    }

    // This wait's own timeout reaches the SDK as a failure, not as a cancellation. The caller's own cancellation or
    // timeout stays what it is: the caller's coroutine is no longer active then.
    private suspend fun <T> waitForJs(what: String, block: suspend () -> T): T = try {
        withTimeout(waitMillis) { block() }
    } catch (e: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        val seconds = if (waitMillis % 1000 == 0L) "${waitMillis / 1000}" else "${waitMillis / 1000.0}"
        throw JsAnswerException("Gave up waiting $seconds s for $what.")
    }

    internal companion object {
        private val all = ConcurrentHashMap<String, JsQuestions>()

        fun find(key: String): JsQuestions? = all[key]

        fun jsGone() = all.values.forEach { it.jsGone() }

        /** For tests, which make questions for the same key again: forgets [questions]. */
        fun forget(questions: JsQuestions) {
            all.remove(questions.key, questions)
        }
    }
}

/** Where an optional question keeps, across launches, whether JS had its function when it last set or removed one. */
internal class JsFunctionMemory(
    val recall: (key: String) -> Boolean,
    val remember: (key: String, hasFunction: Boolean) -> Unit,
) {
    companion object {
        /** Keeps nothing: what a required question has, and tests that don't look. */
        val none = JsFunctionMemory({ false }, { _, _ -> })
    }
}

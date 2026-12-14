package com.lokalapps.sdk.core.reactnative.questions

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.facebook.react.ReactApplication
import com.lokalapps.sdk.core.app.HostApp
import com.lokalapps.sdk.core.logging.Log
import com.lokalapps.sdk.core.reactnative.LokalCoreModule

internal const val JS_QUESTION_EVENT = "onJsQuestion"

/** The file optional questions keep what JS did in ([JsFunctionMemory]): Core's own, so no app's or SDK's keys meet it. */
internal const val JS_FUNCTION_MEMORY_FILE = "lokal.core.reactnative.questions"

/** Core's module while JS runs: it carries every SDK's questions to JS ([JsQuestions]). */
internal object JsBridge {
    @Volatile private var module: LokalCoreModule? = null

    /**
     * A new JS. On a reload, Expo may create the next module before it destroys the last one, so another module here
     * means the JS it stood for went away: its questions fail now, and don't reach the new JS before its answerer.
     */
    fun attach(module: LokalCoreModule) {
        val replaced = synchronized(this) {
            val last = this.module
            this.module = module
            last != null && last !== module
        }
        if (replaced) JsQuestions.jsGone()
    }

    /** JS went away. Only the module that's attached detaches: a reload may create the next one first. */
    fun detach(module: LokalCoreModule) {
        val detached = synchronized(this) {
            if (this.module !== module) return@synchronized false
            this.module = null
            true
        }
        if (detached) JsQuestions.jsGone()
    }

    // The module keeps its emitter. It throws if JS is gone from under it (the module's context went away), which is
    // no answer, so it reaches the SDK as one.
    fun emit(key: String, callId: String, payload: Map<String, Any?>) {
        val module = module ?: throw JsAnswerException("JS isn't running, so it can't answer $key.")
        try {
            module.sendEvent(JS_QUESTION_EVENT, mapOf("key" to key, "callId" to callId, "payload" to payload))
        } catch (e: IllegalArgumentException) {
            throw JsAnswerException("JS isn't running, so it can't answer $key: ${e.message}")
        }
    }

    /**
     * What optional questions keep, one value per key, in the app's own storage. Before Core starts there's no app to
     * keep it in: nothing is recalled then, and nothing kept, with a warning.
     */
    val memory = JsFunctionMemory(
        recall = { key -> preferences()?.getBoolean(key, false) ?: false },
        remember = { key, hasFunction ->
            val preferences = preferences()
            if (preferences == null) {
                Log.w { "JS set or removed its $key function before Core started, so the next launch won't know it did." }
            } else {
                preferences.edit().putBoolean(key, hasFunction).apply()
            }
        },
    )

    private fun preferences() = HostApp.application?.getSharedPreferences(JS_FUNCTION_MEMORY_FILE, Context.MODE_PRIVATE)

    /**
     * Starts React Native without a screen when no JS is running, as when a push started the app. The app's
     * `index.ts` then runs and sets its functions. Starting a host that runs already changes nothing.
     */
    fun startJsIfNeeded() {
        if (module != null) return
        val host = (HostApp.application as? ReactApplication)?.reactHost
        if (host == null) {
            Log.w { "An SDK needs JS, which isn't running, and the app has no ReactHost to start it. Waiting for JS." }
            return
        }
        Log.i { "An SDK needs JS, which isn't running: starting React Native without a screen." }
        Handler(Looper.getMainLooper()).post { host.start() }
    }
}

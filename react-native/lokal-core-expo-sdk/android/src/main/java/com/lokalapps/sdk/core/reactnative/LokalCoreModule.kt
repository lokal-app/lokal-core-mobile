package com.lokalapps.sdk.core.reactnative

import com.lokalapps.sdk.core.app.DeviceLock
import com.lokalapps.sdk.core.logging.Log
import com.lokalapps.sdk.core.reactnative.json.toBridgeMap
import com.lokalapps.sdk.core.reactnative.kmphost.LokalBridgePermissions
import com.lokalapps.sdk.core.reactnative.logging.LokalLoggerRegistry
import com.lokalapps.sdk.core.reactnative.questions.JS_QUESTION_EVENT
import com.lokalapps.sdk.core.reactnative.questions.JsBridge
import com.lokalapps.sdk.core.reactnative.questions.JsQuestions
import expo.modules.kotlin.functions.Coroutine
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** What Core offers every Lokal SDK in the app: the one logger they all share, their questions for JS, permissions, and the phone's lock. */
class LokalCoreModule : Module() {
    override fun definition() = ModuleDefinition {
        Name("LokalCore")
        Events(JS_QUESTION_EVENT)

        OnCreate { JsBridge.attach(this@LokalCoreModule) }

        // JS went away, for example on a reload: questions waiting for it fail, and new ones wait for the next JS.
        OnDestroy { JsBridge.detach(this@LokalCoreModule) }

        // Null stops logging for every Lokal SDK.
        Function("setLogger") { handle: String? ->
            Log.setLogger(handle?.let(LokalLoggerRegistry::get))
        }

        // False keeps the app's own Log lines off the logger: listeners still get them.
        Function("setAppLinesPrinted") { printed: Boolean -> Log.setAppLinesPrinted(printed) }

        // An SDK's TS answers its questions (LokalCore.answerQuestions). False for a key no SDK asks.
        Function("setJsAnswerer") { key: String, set: Boolean ->
            JsQuestions.find(key)?.setJsHasFunction(set) != null
        }
        // JS's answer as JSON text: Expo's converter can't take a null nested inside an object. The answer isn't
        // named when it's the wrong shape: it can hold credentials.
        Function("answerJsQuestion") { key: String, callId: String, dataJson: String ->
            val questions = JsQuestions.find(key) ?: return@Function false
            when (val data = Json.parseToJsonElement(dataJson)) {
                JsonNull -> questions.resolve(callId, null)
                is JsonObject -> questions.resolve(callId, data.toBridgeMap())
                else -> questions.reject(callId, "its answer is not an object or null.")
            }
        }
        Function("failJsQuestion") { key: String, callId: String, message: String ->
            JsQuestions.find(key)?.reject(callId, message) ?: false
        }

        // Core's Permissions, by name: "MICROPHONE" in, "GRANTED" out.
        AsyncFunction("permissionState") Coroutine { permission: String -> LokalBridgePermissions.state(permission) }
        // A step as JSON text: JS answers it before Core takes it, and gets the state's name back.
        AsyncFunction("permissionNextStep") Coroutine { permission: String -> LokalBridgePermissions.nextStep(permission) }
        AsyncFunction("permissionTakeStep") Coroutine { step: String -> LokalBridgePermissions.takeStep(step) }

        // Core's DeviceLock: whether the phone is locked, and the system's unlock screen.
        Function("isDeviceLocked") { DeviceLock.isLocked() }
        AsyncFunction("requestUnlock") Coroutine { -> DeviceLock.requestUnlock() }
    }
}

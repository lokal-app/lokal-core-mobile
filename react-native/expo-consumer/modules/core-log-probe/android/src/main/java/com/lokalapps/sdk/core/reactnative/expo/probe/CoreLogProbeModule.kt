package com.lokalapps.sdk.core.reactnative.expo.probe

import com.lokalapps.sdk.core.logging.Log
import com.lokalapps.sdk.core.reactnative.kmphost.LokalBridgeJson
import com.lokalapps.sdk.core.reactnative.json.toBridgeMap
import com.lokalapps.sdk.core.reactnative.json.toJsonObject
import expo.modules.kotlin.modules.Module
import kotlinx.serialization.json.JsonObject
import expo.modules.kotlin.modules.ModuleDefinition

/** Test only: writes to Core's Log the way an SDK does, so the app can check what its logger gets. */
class CoreLogProbeModule : Module() {
    override fun definition() = ModuleDefinition {
        Name("CoreLogProbe")

        Function("d") { message: String, forceLog: Boolean, tag: String? -> Log.d(tag, forceLog) { message } }
        Function("i") { message: String, forceLog: Boolean, tag: String? -> Log.i(tag, forceLog) { message } }
        Function("w") { message: String, forceLog: Boolean, tag: String? -> Log.w(tag, forceLog) { message } }

        Function("e") { message: String, forceLog: Boolean, tag: String?, withError: Boolean ->
            Log.e(if (withError) IllegalStateException("Probe error") else null, tag, forceLog) { message }
        }

        Function("nonFatal") { message: String, extras: Map<String, String> ->
            Log.nonFatal(IllegalArgumentException("Probe non-fatal"), extras) { message }
        }

        // Logs from another thread, as SDKs often do.
        Function("iFromBackground") { message: String ->
            Thread({ Log.i { message } }, "core-log-probe").start()
        }

        // A JS object through Core's JSON helpers into a Kotlin JsonObject and back, with Kotlin's JSON text.
        Function("jsonRoundTrip") { value: Map<String, Any?> ->
            val json = LokalBridgeJson.parse(LokalBridgeJson.toText(value.toJsonObject())) as JsonObject
            mapOf("text" to LokalBridgeJson.toText(json), "value" to json.toBridgeMap())
        }
    }
}

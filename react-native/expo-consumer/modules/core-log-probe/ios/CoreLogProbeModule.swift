import ExpoModulesCore
import LokalReactNativeCore
import LokalSdkKmp

/// Test only: writes to Core's Log the way an SDK does, so the app can check what its logger gets.
public final class CoreLogProbeModule: Module {
  public func definition() -> ModuleDefinition {
    Name("CoreLogProbe")

    Function("d") { (message: String, forceLog: Bool, tag: String?) in Log.shared.d(tag: tag, forceLog: forceLog) { message } }
    Function("i") { (message: String, forceLog: Bool, tag: String?) in Log.shared.i(tag: tag, forceLog: forceLog) { message } }
    Function("w") { (message: String, forceLog: Bool, tag: String?) in Log.shared.w(tag: tag, forceLog: forceLog) { message } }

    Function("e") { (message: String, forceLog: Bool, tag: String?, withError: Bool) in
      let error = withError ? KotlinThrowable(message: "Probe error") : nil
      Log.shared.e(throwable: error, tag: tag, forceLog: forceLog) { message }
    }

    Function("nonFatal") { (message: String, extras: [String: String]) in
      Log.shared.nonFatal(throwable: KotlinThrowable(message: "Probe non-fatal"), extras: extras) { message }
    }

    // Logs from another thread, as SDKs often do.
    Function("iFromBackground") { (message: String) in
      DispatchQueue.global().async { Log.shared.i(tag: nil, forceLog: false) { message } }
    }

    // A JS object through Core's JSON helpers into a Kotlin JsonObject and back, with Kotlin's JSON text.
    Function("jsonRoundTrip") { (value: [String: Any]) throws -> [String: Any] in
      // Kotlin's JsonObject stays opaque to Swift (Any) and is only handed back to Kotlin.
      let json = try LokalBridgeJson.shared.parse(text: BridgeJson.text(from: value))
      return ["text": try LokalBridgeJson.shared.toText(json: json), "value": try BridgeJson.value(fromKotlin: json)]
    }
  }
}

import ExpoModulesCore
import Foundation
import LokalSdkKmp

/// What Core offers every Lokal SDK in the app: the one logger they all share, their questions for JS, permissions, and the phone's lock.
public final class LokalCoreModule: Module {
  public func definition() -> ModuleDefinition {
    Name("LokalCore")
    Events(jsQuestionEvent)

    OnCreate {
      JsBridge.shared.attach(self)
    }

    // JS went away, for example on a reload: questions waiting for it fail, and new ones wait for the next JS.
    OnDestroy {
      JsBridge.shared.detach(self)
    }

    // Null stops logging for every Lokal SDK.
    Function("setLogger") { (handle: String?) throws in
      guard let handle else {
        Log.shared.setLogger(logger: nil)
        return
      }
      guard let logger = LokalLoggerRegistry.get(handle) else {
        throw UnknownLokalLoggerException(handle)
      }
      Log.shared.setLogger(logger: logger)
    }

    // False keeps the app's own Log lines off the logger: listeners still get them.
    Function("setAppLinesPrinted") { (printed: Bool) in
      Log.shared.setAppLinesPrinted(printed: printed)
    }

    // An SDK's TS answers its questions (LokalCore.answerQuestions). False for a key no SDK asks.
    Function("setJsAnswerer") { (key: String, set: Bool) -> Bool in
      guard let questions = JsQuestions.find(key) else { return false }
      questions.setJsHasFunction(set)
      return true
    }
    // JS's answer as JSON text, as on Android, where Expo can't take a null nested inside an object. The answer
    // isn't named when it's the wrong shape: it can hold credentials.
    Function("answerJsQuestion") { (key: String, callId: String, dataJson: String) throws -> Bool in
      guard let questions = JsQuestions.find(key) else { return false }
      let data = try JSONSerialization.jsonObject(with: Data(dataJson.utf8), options: [.fragmentsAllowed])
      if data is NSNull { return questions.resolve(callId, nil) }
      guard let object = data as? [String: Any] else {
        return questions.reject(callId, "its answer is not an object or null.")
      }
      return questions.resolve(callId, object)
    }
    Function("failJsQuestion") { (key: String, callId: String, message: String) -> Bool in
      JsQuestions.find(key)?.reject(callId, message) ?? false
    }

    // Core's Permissions, by name: "MICROPHONE" in, "GRANTED" out.
    AsyncFunction("permissionState") { (permission: String) async throws -> String in
      try await LokalBridgePermissions.shared.state(permission: permission)
    }
    // A step as JSON text: JS answers it before Core takes it, and gets the state's name back.
    AsyncFunction("permissionNextStep") { (permission: String) async throws -> String? in
      try await LokalBridgePermissions.shared.nextStep(permission: permission)
    }
    AsyncFunction("permissionTakeStep") { (step: String) async throws -> String in
      try await LokalBridgePermissions.shared.takeStep(step: step)
    }

    // Core's DeviceLock. An iOS app is never shown over the lock screen: never locked, and unlocked at once.
    Function("isDeviceLocked") { () -> Bool in
      DeviceLock.shared.isLocked()
    }
    AsyncFunction("requestUnlock") { () async throws -> Bool in
      try await DeviceLock.shared.requestUnlock().boolValue
    }
  }
}

/// Reaches JS with the code `ERR_UNKNOWN_LOKAL_LOGGER`, as on Android.
final class UnknownLokalLoggerException: GenericException<String> {
  override var code: String { "ERR_UNKNOWN_LOKAL_LOGGER" }

  override var reason: String {
    "Unknown LokalLogger: \(param). It was destroyed, or made before a reload."
  }
}

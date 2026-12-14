import ExpoModulesCore
import Foundation

// JsQuestions.swift needs nothing of Expo's, so its tests run without an app (Package.swift). What ties the
// questions to Core's module is here.
public extension JsQuestions {
  convenience init(key: String, waitSeconds: Int = 30, optional: Bool = false, onJsFunction: @escaping (Bool) -> Void = { _ in }) {
    let defaults = UserDefaults(suiteName: JsFunctionMemory.suiteName) ?? .standard
    self.init(key: key, wait: TimeInterval(waitSeconds), optional: optional, memory: .defaults(defaults),
              onJsFunction: onJsFunction, emit: JsBridge.shared.emit)
  }
}

/// Core's module while JS runs: it carries every SDK's questions to JS.
final class JsBridge: @unchecked Sendable {
  static let shared = JsBridge()

  private let lock = NSLock()
  private weak var module: LokalCoreModule?

  /// A new JS. On a reload, Expo may create the next module before it destroys the last one, so another module here
  /// means the JS it stood for went away: its questions fail now, and don't reach the new JS before its answerer.
  func attach(_ module: LokalCoreModule) {
    let replaced = lock.withLock { () -> Bool in
      let last = self.module
      self.module = module
      return last != nil && last !== module
    }
    if replaced { JsQuestions.jsGone() }
  }

  /// JS went away. Only the module that's attached detaches: a reload may create the next one first.
  func detach(_ module: LokalCoreModule) {
    let detached = lock.withLock { () -> Bool in
      guard self.module === module else { return false }
      self.module = nil
      return true
    }
    if detached { JsQuestions.jsGone() }
  }

  // A module whose app context went away sends nothing, silently: that's no JS to answer, so it fails here instead.
  func emit(_ key: String, _ callId: String, _ payload: [String: Any]) throws {
    guard let module = lock.withLock({ self.module }), module.appContext != nil else {
      throw JsAnswerError(message: "JS isn't running, so it can't answer \(key).")
    }
    module.sendEvent(jsQuestionEvent, ["key": key, "callId": callId, "payload": payload])
  }
}

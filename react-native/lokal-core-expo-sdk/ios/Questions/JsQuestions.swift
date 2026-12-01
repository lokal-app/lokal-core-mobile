import ExpoModulesCore
import Foundation

let jsQuestionEvent = "onJsQuestion"

/// Why JS gave no answer: it never set its function, timed out, failed, or went away. Treat it as a failed backend.
public struct JsAnswerError: LocalizedError {
  public let message: String
  public init(message: String) { self.message = message }
  public var errorDescription: String? { message }
}

/// One kind of question an SDK's native code asks the app's JS, such as "give me fresh credentials". `key`, such as
/// `calling.connectRequest`, names it to JS, where the SDK's TS answers it with `LokalCore.answerQuestions(key, ...)`.
/// Core's module carries the questions and answers, so the SDK's own module needs nothing for them.
///
/// Native may ask before JS runs (a push launched the app) or while it reloads, so a question waits for JS to set its
/// function, then for its answer, up to `waitSeconds` each time. Every question finishes once: the lock hands each one
/// to whoever takes it first, an answer or a timeout.
///
/// `onJsFunction` hears whether JS can answer: false when JS removed its function; true when JS set it, and while JS
/// may still set it: when this is made, before JS runs, and when JS went away. So an SDK sets its stand-in providers
/// there, and making its questions at launch is all its setup. Make one per key, for the app's life: a second one for
/// a key is a programming error, and stops the app.
public final class JsQuestions: @unchecked Sendable {
  public typealias Answer = Result<[String: Any]?, Error>

  /// A question in flight. `timeout` is the wait it's in, cancelled when it finishes, so nothing outlives it.
  private final class Question {
    let payload: [String: Any]
    let finish: (Answer) -> Void
    var timeout: DispatchWorkItem?

    init(payload: [String: Any], finish: @escaping (Answer) -> Void) {
      self.payload = payload
      self.finish = finish
    }
  }

  private static let registryLock = NSLock()
  private static var all: [String: JsQuestions] = [:]

  public let key: String
  private let wait: TimeInterval
  private let onJsFunction: (Bool) -> Void
  private let emit: (String, String, [String: Any]) throws -> Void
  private let lock = NSLock()
  private var jsHasFunction = false
  private var notSent: [String: Question] = [:]
  private var sent: [String: Question] = [:]

  public convenience init(key: String, waitSeconds: Int = 30, onJsFunction: @escaping (Bool) -> Void = { _ in }) {
    self.init(key: key, wait: TimeInterval(waitSeconds), onJsFunction: onJsFunction, emit: JsBridge.shared.emit)
  }

  /// For tests: a short `wait`, and `emit` in place of Core's module.
  init(key: String, wait: TimeInterval, onJsFunction: @escaping (Bool) -> Void, emit: @escaping (String, String, [String: Any]) throws -> Void) {
    self.key = key
    self.wait = wait
    self.onJsFunction = onJsFunction
    self.emit = emit
    let first = Self.registryLock.withLock { () -> Bool in
      guard Self.all[key] == nil else { return false }
      Self.all[key] = self
      return true
    }
    precondition(first, "JsQuestions for \(key) exist already. Make one per key, for the app's life.")
    onJsFunction(true)
  }

  static func find(_ key: String) -> JsQuestions? {
    registryLock.withLock { all[key] }
  }

  static func jsGone() {
    registryLock.withLock { Array(all.values) }.forEach { $0.jsGone() }
  }

  /// For tests, which make questions for the same key again: forgets `questions`.
  static func forget(_ questions: JsQuestions) {
    registryLock.withLock {
      if all[questions.key] === questions { all[questions.key] = nil }
    }
  }

  /// Asks JS, with `payload` for the SDK's TS (convert records with `toDictionary()`). `finish` gets JS's data (nil
  /// when JS answered with none) or a `JsAnswerError`.
  public func ask(payload: [String: Any], finish: @escaping (Answer) -> Void) {
    let callId = UUID().uuidString
    let question = Question(payload: payload, finish: finish)
    let sendNow = lock.withLock { () -> Bool in
      if jsHasFunction {
        sent[callId] = question
        return true
      }
      notSent[callId] = question
      question.timeout = timeout(callId, unsent: true, waitingFor: "JS to answer \(key) questions")
      return false
    }
    if sendNow { dispatch(callId, question) }
  }

  func setJsHasFunction(_ set: Bool) {
    let ready = lock.withLock { () -> [String: Question] in
      jsHasFunction = set
      guard set else { return [:] }
      let ready = notSent
      notSent = [:]
      // Each leaves its wait for the function, and starts its wait for the answer in dispatch.
      ready.values.forEach { $0.timeout?.cancel(); $0.timeout = nil }
      sent.merge(ready) { current, _ in current }
      return ready
    }
    onJsFunction(set)
    ready.forEach { dispatch($0.key, $0.value) }
  }

  /// JS's answer. False when the question isn't waiting any more: it timed out, or JS answered twice.
  func resolve(_ callId: String, _ data: [String: Any]?) -> Bool {
    guard let question = take(callId, unsent: false) else { return false }
    question.finish(.success(data))
    return true
  }

  func reject(_ callId: String, _ message: String) -> Bool {
    guard let question = take(callId, unsent: false) else { return false }
    question.finish(.failure(JsAnswerError(message: "JS couldn't answer \(key): \(message)")))
    return true
  }

  /// JS went away: fails every question JS was asked, and waits for the next JS's function.
  private func jsGone() {
    let failed = lock.withLock { () -> [Question] in
      jsHasFunction = false
      let failed = Array(sent.values)
      sent = [:]
      failed.forEach { $0.timeout?.cancel(); $0.timeout = nil }
      return failed
    }
    failed.forEach { $0.finish(.failure(JsAnswerError(message: "JS went away before it answered \(key)."))) }
    onJsFunction(true)
  }

  private func dispatch(_ callId: String, _ question: Question) {
    do {
      try emit(key, callId, question.payload)
    } catch {
      take(callId, unsent: false)?.finish(.failure(error))
      return
    }
    // Only while it still waits: an answer may have taken it already.
    lock.withLock {
      guard sent[callId] === question else { return }
      question.timeout = timeout(callId, unsent: false, waitingFor: "JS to answer \(key) question \(callId)")
    }
  }

  /// Fails the question after the wait, unless it's cancelled first. Call with the lock held.
  private func timeout(_ callId: String, unsent: Bool, waitingFor what: String) -> DispatchWorkItem {
    let seconds = wait.rounded() == wait ? "\(Int(wait))" : "\(wait)"
    let item = DispatchWorkItem { [weak self] in
      self?.take(callId, unsent: unsent)?.finish(.failure(JsAnswerError(message: "Gave up waiting \(seconds) s for \(what).")))
    }
    DispatchQueue.global().asyncAfter(deadline: .now() + wait, execute: item)
    return item
  }

  /// The question, out of its wait, so it finishes once. Nil when it finished already.
  @discardableResult
  private func take(_ callId: String, unsent: Bool) -> Question? {
    lock.withLock {
      let question = unsent ? notSent.removeValue(forKey: callId) : sent.removeValue(forKey: callId)
      question?.timeout?.cancel()
      question?.timeout = nil
      return question
    }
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

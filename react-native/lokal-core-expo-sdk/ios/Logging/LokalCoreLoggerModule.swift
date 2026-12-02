import ExpoModulesCore
import Foundation
import LokalSdkKmp

private let callDebug = "callD"
private let callInfo = "callI"
private let callWarning = "callW"
private let callError = "callE"
private let callNonFatal = "callNonFatal"

/// The loggers JS made, by handle. JS keeps only the handle; Core gets the logger itself. Each logger remembers the
/// module that made it: on a reload, Expo may create the next module before it destroys the last one, so a module
/// going away forgets only its own loggers, never the next JS's.
/// Core may log from any thread, so every access holds the lock.
enum LokalLoggerRegistry {
  private struct Entry {
    let logger: any LokalLogger
    let owner: ObjectIdentifier
  }

  private static let lock = NSLock()
  private static var loggers: [String: Entry] = [:]

  static func add(_ logger: any LokalLogger, as handle: String, owner: AnyObject) {
    lock.withLock { loggers[handle] = Entry(logger: logger, owner: ObjectIdentifier(owner)) }
  }

  static func get(_ handle: String) -> (any LokalLogger)? {
    lock.withLock { loggers[handle]?.logger }
  }

  static func remove(_ handle: String) -> (any LokalLogger)? {
    lock.withLock { loggers.removeValue(forKey: handle)?.logger }
  }

  /// Forgets the loggers `owner` made, and gives them.
  static func removeAll(ownedBy owner: AnyObject) -> [any LokalLogger] {
    let id = ObjectIdentifier(owner)
    return lock.withLock {
      let owned = loggers.filter { $0.value.owner == id }
      owned.keys.forEach { loggers.removeValue(forKey: $0) }
      return owned.values.map(\.logger)
    }
  }
}

/// Loggers written in JS. Each call Core makes on one becomes an event, tagged with the logger's handle.
public final class LokalCoreLoggerModule: Module {
  public func definition() -> ModuleDefinition {
    Name("LokalCoreLogger")
    Events(callDebug, callInfo, callWarning, callError, callNonFatal)

    Function("create") { () -> String in
      let handle = UUID().uuidString
      let logger = JsLogger(handle: handle) { [weak self] name, body in
        self?.sendEvent(name, body)
      }
      LokalLoggerRegistry.add(logger, as: handle, owner: self)
      return handle
    }

    Function("destroy") { (handle: String) in
      guard let logger = LokalLoggerRegistry.remove(handle) else { return }
      // Core would keep calling it, so uninstall it too.
      if Log.shared.currentLogger === logger {
        Log.shared.setLogger(logger: nil)
      }
    }

    // A reload makes a new JS runtime. This module's loggers can't be reached any more, so Core stops calling them.
    // The next JS's loggers stay, even if its module came first.
    OnDestroy {
      let gone = LokalLoggerRegistry.removeAll(ownedBy: self)
      if let current = Log.shared.currentLogger, gone.contains(where: { $0 === current }) {
        Log.shared.setLogger(logger: nil)
      }
    }
  }
}

private final class JsLogger: NSObject, LokalLogger {
  private let handle: String
  private let emit: (String, [String: Any]) -> Void

  init(handle: String, emit: @escaping (String, [String: Any]) -> Void) {
    self.handle = handle
    self.emit = emit
  }

  func d(tag: String?, forceLog: Bool, message: () -> String) {
    send(callDebug, ["tag": tag ?? NSNull(), "forceLog": forceLog, "message": message()])
  }

  func i(tag: String?, forceLog: Bool, message: () -> String) {
    send(callInfo, ["tag": tag ?? NSNull(), "forceLog": forceLog, "message": message()])
  }

  func w(tag: String?, forceLog: Bool, message: () -> String) {
    send(callWarning, ["tag": tag ?? NSNull(), "forceLog": forceLog, "message": message()])
  }

  func e(throwable: KotlinThrowable?, tag: String?, forceLog: Bool, message: () -> String) {
    send(callError, [
      "error": throwable?.toJsError() ?? NSNull(),
      "tag": tag ?? NSNull(),
      "forceLog": forceLog,
      "message": message(),
    ])
  }

  func nonFatal(throwable: KotlinThrowable, extras: [String: String], message: () -> String) {
    send(callNonFatal, ["error": throwable.toJsError(), "extras": extras, "message": message()])
  }

  // sendEvent hands the event to the JS runtime, so it's safe from any thread, and keeps Core's order.
  private func send(_ event: String, _ body: [String: Any]) {
    var payload = body
    payload["handle"] = handle
    emit(event, payload)
  }
}

private extension KotlinThrowable {
  func toJsError() -> [String: Any] {
    [
      "type": String(describing: type(of: self)),
      "message": message ?? NSNull(),
      "description": description(),
      "stack": stackText(),
    ]
  }

  /// Laid out like Kotlin's `stackTraceToString()` on Android, causes included.
  func stackText() -> String {
    var lines: [String] = []
    var current: KotlinThrowable? = self
    while let throwable = current {
      lines.append(throwable === self ? throwable.description() : "Caused by: \(throwable.description())")
      let frames = throwable.getStackTrace()
      for index in 0..<frames.size {
        if let frame = frames.get(index: index) {
          lines.append("\tat \(frame)")
        }
      }
      current = throwable.cause
    }
    return lines.joined(separator: "\n")
  }
}

import Foundation

/// Native objects JS holds by ID, such as an SDK's calls. Each object gets one ID, by identity, so JS keeps one object
/// per native one (`JsObjectCache` in TS), and native finds the object again by its ID. The SDK decides when to
/// `release` one, and tells JS to drop it. Any thread.
public final class JsObjects<T: AnyObject>: @unchecked Sendable {
  private let lock = NSLock()
  private var byId: [String: T] = [:]
  private var ids: [ObjectIdentifier: String] = [:]

  public init() {}

  /// `value`'s ID. The first time, a new one, and `onNew` runs with it (outside the lock), for example to start
  /// sending its changes.
  @discardableResult
  public func id(of value: T, onNew: (String) -> Void = { _ in }) -> String {
    let key = ObjectIdentifier(value)
    let (id, isNew) = lock.withLock { () -> (String, Bool) in
      if let id = ids[key] { return (id, false) }
      let id = UUID().uuidString
      byId[id] = value
      ids[key] = id
      return (id, true)
    }
    if isNew { onNew(id) }
    return id
  }

  /// Nil once released, or for an ID this never gave.
  public func get(_ id: String) -> T? {
    lock.withLock { byId[id] }
  }

  /// Forgets `id`'s object, so `get` gives nil and the object gets a new ID if it comes back. False when it wasn't known.
  @discardableResult
  public func release(_ id: String) -> Bool {
    lock.withLock {
      guard let value = byId.removeValue(forKey: id) else { return false }
      ids.removeValue(forKey: ObjectIdentifier(value))
      return true
    }
  }
}

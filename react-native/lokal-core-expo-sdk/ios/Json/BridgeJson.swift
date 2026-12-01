import Foundation
import LokalSdkKmp

/// JS values to and from Kotlin's JSON values, for the Swift side of Lokal's React Native packages.
///
/// Never take a Kotlin JSON value under its type. A JsonObject is also a Map, so Swift sees it as
/// `[String: JsonElement]` and converts it at once; a nested object inside arrives as a dictionary, not a
/// JsonElement, and the app aborts. So:
/// - **To Kotlin,** hand JSON as text (`text(from:)`); SDKs read it with their `fromJson`.
/// - **From Kotlin,** read a JSON property with `property(_:of:)`, or pass a value you got as `Any` to
///   `value(fromKotlin:)`. Both turn it into text inside Kotlin, then into a JS value.
///
/// Expo hands Swift a JS object as `[String: Any]` and sends one back to JS as an object.
public enum BridgeJson {
  public enum Failure: LocalizedError {
    case notJson(String)

    public var errorDescription: String? {
      switch self {
      case .notJson(let why): return "Not valid JSON: \(why)"
      }
    }
  }

  /// A JS value as JSON text. Throws for a value JSON can't hold.
  public static func text(from value: Any) throws -> String {
    // JSONSerialization raises an Objective-C exception, not a Swift error, for what it can't write. Check first.
    let finite = (value as? NSNumber).map { $0.doubleValue.isFinite } ?? true
    let single = value is String || value is NSNumber || value is NSNull
    guard finite, single || JSONSerialization.isValidJSONObject(value) else {
      throw Failure.notJson("JSON can't hold a \(type(of: value)).")
    }
    let data = try JSONSerialization.data(withJSONObject: value, options: [.fragmentsAllowed])
    guard let text = String(data: data, encoding: .utf8) else { throw Failure.notJson("not UTF-8") }
    return text
  }

  /// A Kotlin JSON value, held as `Any`, as a JS value: object, array, string, boolean, number or NSNull.
  public static func value(fromKotlin json: Any) throws -> Any {
    let text: String
    do {
      text = try LokalBridgeJson.shared.toText(json: json)
    } catch {
      throw Failure.notJson(error.localizedDescription)
    }
    do {
      return try JSONSerialization.jsonObject(with: Data(text.utf8), options: [.fragmentsAllowed])
    } catch {
      throw Failure.notJson(error.localizedDescription)
    }
  }

  /// A Kotlin object's JSON property, such as a call's `metadata`, as a JS value. Nil when the property is null.
  /// Reads it through Objective-C key-value coding, which skips Swift's typed conversion.
  public static func property(_ name: String, of object: NSObject) throws -> Any? {
    guard let json = object.value(forKey: name) else { return nil }
    return try value(fromKotlin: json)
  }
}

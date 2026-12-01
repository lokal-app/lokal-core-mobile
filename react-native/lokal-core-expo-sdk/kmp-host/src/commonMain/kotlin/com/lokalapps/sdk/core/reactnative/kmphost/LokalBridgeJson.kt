package com.lokalapps.sdk.core.reactnative.kmphost

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * JSON text to and from Kotlin's JSON values, for the Swift side of Lokal's React Native packages.
 *
 * Swift must never take a Kotlin JSON value under its type. A JsonObject is also a Map, so Swift sees it as
 * [String: JsonElement] and converts it at once; a nested object inside arrives as a dictionary, not a
 * JsonElement, and the app aborts. So these take and return Kotlin JSON values as Any: opaque to Swift,
 * which only hands them back to Kotlin. Swift gives Kotlin JSON as text, which SDKs read with their fromJson.
 *
 * This project needs a source file: Kotlin/Native skips linking a framework whose project has none.
 */
public object LokalBridgeJson {
    /** Parses [text] as a Kotlin JSON value. Throws IllegalArgumentException, saying why, if it isn't JSON. */
    @Throws(IllegalArgumentException::class)
    public fun parse(text: String): Any = try {
        Json.parseToJsonElement(text)
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("Not valid JSON: ${e.message}", e)
    }

    /** A Kotlin JSON value, such as a JsonObject property Swift read, as JSON text. */
    @Throws(IllegalArgumentException::class)
    public fun toText(json: Any): String =
        (json as? JsonElement ?: throw IllegalArgumentException("Not a Kotlin JSON value: ${json::class.simpleName}")).toString()
}

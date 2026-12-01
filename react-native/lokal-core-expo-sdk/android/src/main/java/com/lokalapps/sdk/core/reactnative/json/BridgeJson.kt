package com.lokalapps.sdk.core.reactnative.json

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull

// JS values to and from Kotlin's JSON types, for the Android side of Lokal's React Native packages.
// Expo hands a JS object to Kotlin as Map<String, Any?>, and sends a Map back to JS as an object.

/** Thrown for a JS value that JSON can't hold. */
class BridgeJsonException(message: String) : IllegalArgumentException(message)

/** A JS object as a JsonObject. */
fun Map<String, Any?>.toJsonObject(): JsonObject = JsonObject(mapValues { (_, value) -> value.toJsonElement() })

/** A JS value as a JsonElement. Throws [BridgeJsonException] for a value JSON can't hold. */
fun Any?.toJsonElement(): JsonElement = when (this) {
    null -> JsonNull
    is JsonElement -> this
    is String -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is Double -> wholeOrFraction(this)
    is Float -> wholeOrFraction(toDouble())
    is Number -> JsonPrimitive(this)
    is Map<*, *> -> JsonObject(entries.associate { (key, value) -> key.toString() to value.toJsonElement() })
    is List<*> -> JsonArray(map { it.toJsonElement() })
    is Array<*> -> JsonArray(map { it.toJsonElement() })
    else -> throw BridgeJsonException("JSON can't hold a ${this::class.simpleName}.")
}

/** A JsonObject as a JS object. */
fun JsonObject.toBridgeMap(): Map<String, Any?> = mapValues { (_, value) -> value.toBridgeValue() }

/** A JsonElement as a JS value: object, array, string, boolean, number or null. */
fun JsonElement.toBridgeValue(): Any? = when (this) {
    JsonNull -> null
    is JsonObject -> toBridgeMap()
    is JsonArray -> map { it.toBridgeValue() }
    is JsonPrimitive -> when {
        isString -> content
        booleanOrNull != null -> boolean
        longOrNull != null -> long
        doubleOrNull != null -> double
        else -> content
    }
}

// JS has one number type, so 42 arrives as 42.0. A whole number within JS's safe range goes back to an integer,
// so the backend gets 42 as it sent it. NaN and Infinity aren't JSON, so they fail here, as on iOS.
private const val MAX_SAFE_JS_INTEGER = 9_007_199_254_740_991.0

private fun wholeOrFraction(value: Double): JsonPrimitive = when {
    !value.isFinite() -> throw BridgeJsonException("JSON can't hold $value.")
    value % 1.0 == 0.0 && value in -MAX_SAFE_JS_INTEGER..MAX_SAFE_JS_INTEGER -> JsonPrimitive(value.toLong())
    else -> JsonPrimitive(value)
}

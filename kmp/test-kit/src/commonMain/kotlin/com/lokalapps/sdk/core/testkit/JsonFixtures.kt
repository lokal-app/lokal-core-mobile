package com.lokalapps.sdk.core.testkit

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.assertEquals

/** Builds a [JsonObject] from explicit [JsonElement] values. */
fun jsonObjectOf(vararg entries: Pair<String, JsonElement>): JsonObject = JsonObject(entries.toMap())

/** Builds a [JsonObject] whose values are all strings: the usual shape of backend test data. */
fun jsonOf(vararg entries: Pair<String, String>): JsonObject =
    JsonObject(entries.associate { (key, value) -> key to JsonPrimitive(value) })

/**
 * Checks that [actual] has exactly the keys [expected]: none missing, none extra.
 * Use it for JSON an SDK sends to a backend, where the key names are the contract.
 */
fun assertWireKeys(actual: JsonObject, vararg expected: String) = assertEquals(
    expected.toSet(),
    actual.keys,
    "Wire keys differ. Missing: ${expected.toSet() - actual.keys}; unexpected: ${actual.keys - expected.toSet()}.",
)

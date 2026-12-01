package com.lokalapps.sdk.core.reactnative.json

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BridgeJsonTest {
    // What Expo hands Kotlin for a JS object: every number a Double.
    private val fromJs = mapOf(
        "call_id" to "c-1",
        "expires_at" to 1_800_000_000_000.0,
        "ratio" to 0.5,
        "wakes" to true,
        "none" to null,
        "provider_data" to mapOf("channel" to "room", "uids" to listOf(1.0, 2.0)),
    )

    private val json = buildJsonObject {
        put("call_id", "c-1")
        put("expires_at", 1_800_000_000_000)
        put("ratio", 0.5)
        put("wakes", true)
        put("none", JsonNull)
        putJsonObject("provider_data") { put("channel", "room"); putJsonArray("uids") { add(JsonPrimitive(1)); add(JsonPrimitive(2)) } }
    }

    @Test fun aJsObjectBecomesJsonWithWholeNumbersAsIntegers() {
        assertEquals(json, fromJs.toJsonObject())
        assertEquals("""{"call_id":"c-1","expires_at":1800000000000,"ratio":0.5,"wakes":true,"none":null,"provider_data":{"channel":"room","uids":[1,2]}}""", fromJs.toJsonObject().toString())
    }

    @Test fun jsonBecomesJsValues() {
        assertEquals(
            mapOf(
                "call_id" to "c-1",
                "expires_at" to 1_800_000_000_000L,
                "ratio" to 0.5,
                "wakes" to true,
                "none" to null,
                "provider_data" to mapOf("channel" to "room", "uids" to listOf(1L, 2L)),
            ),
            json.toBridgeMap(),
        )
    }

    @Test fun numbersBeyondJsSafeRangeOrNotWholeStayFractions() {
        assertEquals(JsonPrimitive(9.1e15), 9.1e15.toJsonElement())
        assertEquals(JsonPrimitive(1.5), 1.5.toJsonElement())
    }

    /** NaN and Infinity aren't JSON: kotlinx would write them as bare words no parser reads. iOS fails them too. */
    @Test fun notANumberAndInfinityFail() {
        listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Float.NaN).forEach { value ->
            assertThrows(BridgeJsonException::class.java) { value.toJsonElement() }
        }
        assertThrows(BridgeJsonException::class.java) { mapOf("data" to mapOf("score" to Double.NaN)).toJsonObject() }
    }

    @Test fun aValueJsonCantHoldFailsSaying() {
        val error = assertThrows(BridgeJsonException::class.java) { Any().toJsonElement() }
        assertEquals("JSON can't hold a Any.", error.message)
    }
}

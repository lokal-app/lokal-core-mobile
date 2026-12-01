package com.lokalapps.sdk.core.reactnative.kmphost

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LokalBridgeJsonTest {
    private val nested = buildJsonObject {
        put("call_id", "c-1")
        put("expires_at", 1_800_000_000_000)
        put("ratio", 0.5)
        put("wakes", true)
        put("none", JsonNull)
        putJsonObject("provider_data") { put("channel", "room"); putJsonArray("uids") { add(JsonPrimitive(1)); add(JsonPrimitive(2)) } }
    }

    @Test fun textRoundTripsAnObjectExactly() {
        assertEquals(nested, LokalBridgeJson.parse(LokalBridgeJson.toText(nested)))
    }

    @Test fun wholeNumbersStayWhole() {
        val text = LokalBridgeJson.toText(nested)
        assertTrue("\"expires_at\":1800000000000" in text, text)
        assertTrue("\"uids\":[1,2]" in text, text)
    }

    @Test fun anyJsonValueParses() {
        assertEquals(JsonPrimitive(42), LokalBridgeJson.parse("42"))
        assertEquals("[1,2]", LokalBridgeJson.toText(LokalBridgeJson.parse("[1,2]")))
    }

    @Test fun notJsonFailsSayingSo() {
        val error = assertFailsWith<IllegalArgumentException> { LokalBridgeJson.parse("{nope") }
        assertTrue(error.message.orEmpty().startsWith("Not valid JSON"), error.message)
    }

    @Test fun aValueThatIsNotKotlinJsonFailsSayingWhatItWas() {
        val error = assertFailsWith<IllegalArgumentException> { LokalBridgeJson.toText(mapOf("a" to 1)) }
        assertTrue(error.message.orEmpty().startsWith("Not a Kotlin JSON value"), error.message)
    }
}

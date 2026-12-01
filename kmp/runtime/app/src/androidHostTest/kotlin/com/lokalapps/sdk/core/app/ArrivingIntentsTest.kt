package com.lokalapps.sdk.core.app

import kotlin.test.Test
import kotlin.test.assertEquals

class ArrivingIntentsTest {
    private val passed = mutableListOf<Any>()
    private val intents = ArrivingIntents<Any> { passed += it }

    @Test fun aNewScreensIntentIsPassedOn() {
        val opening = Any()
        intents.created(opening, restored = false)
        assertEquals(listOf(opening), passed)
    }

    @Test fun aRestoredScreensOldIntentIsNot() {
        intents.created(Any(), restored = true)
        intents.created(null, restored = false)
        assertEquals(emptyList(), passed)
    }

    @Test fun anIntentThatReachesTwoHooksIsPassedOnOnce() {
        val link = Any()
        intents.arrived(link)
        intents.arrived(link)
        assertEquals(listOf(link), passed)
    }

    @Test fun equalButSeparateIntentsAreEachPassedOn() {
        data class Link(val url: String)
        val first = Link("myapp://call")
        val second = Link("myapp://call")
        intents.arrived(first)
        intents.arrived(second)
        intents.arrived(first)
        assertEquals(3, passed.size, "Each tap brings a new intent, even for the same link")
    }
}

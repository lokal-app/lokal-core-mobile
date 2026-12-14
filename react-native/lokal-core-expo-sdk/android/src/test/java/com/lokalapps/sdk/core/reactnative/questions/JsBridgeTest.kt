package com.lokalapps.sdk.core.reactnative.questions

import com.lokalapps.sdk.core.reactnative.LokalCoreModule
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The bridge with modules Expo never created: enough to see which JS it holds, and that it can't send to one. */
class JsBridgeTest {
    private val first = LokalCoreModule()
    private val second = LokalCoreModule()
    private val available = mutableListOf<Boolean>()
    // A module Expo never created can't send, so the questions don't send: they wait for an answer until JS goes away.
    private val questions = JsQuestions("test.bridge", 10_000, { available += it }, { _, _, _ -> }, {})

    @After fun detachAll() {
        JsBridge.detach(first)
        JsBridge.detach(second)
        JsQuestions.forget(questions)
    }

    /** On a reload, Expo may create the next module before it destroys the last. The last one's JS went away. */
    @Test fun aNewModuleMeansTheLastJsWentAway() = runBlocking {
        JsBridge.attach(first)
        questions.setJsHasFunction(true)
        val asked = async { runCatching { questions.ask(emptyMap()) } }
        yield()
        JsBridge.attach(second)
        assertEquals("JS went away before it answered test.bridge.", asked.await().exceptionOrNull()?.message)
        assertEquals("Made, set, then waiting for the next JS", listOf(true, true, true), available)
        JsBridge.detach(first)
        assertEquals("The last module's destroy changes nothing now", listOf(true, true, true), available)
        JsBridge.detach(second)
        assertEquals(listOf(true, true, true, true), available)
    }

    @Test fun aModuleJsLeftCantSend() {
        JsBridge.attach(first)
        try {
            JsBridge.emit("test.bridge", "1", emptyMap())
            fail("Expected a JsAnswerException")
        } catch (e: JsAnswerException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().startsWith("JS isn't running, so it can't answer test.bridge"))
        }
    }

    @Test fun noModuleCantSend() {
        try {
            JsBridge.emit("test.bridge", "1", emptyMap())
            fail("Expected a JsAnswerException")
        } catch (e: JsAnswerException) {
            assertEquals("JS isn't running, so it can't answer test.bridge.", e.message)
        }
    }
}

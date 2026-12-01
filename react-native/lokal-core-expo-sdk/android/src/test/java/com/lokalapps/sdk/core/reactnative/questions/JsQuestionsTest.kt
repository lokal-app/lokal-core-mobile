package com.lokalapps.sdk.core.reactnative.questions

import kotlinx.coroutines.async
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.After
import org.junit.Test

class JsQuestionsTest {
    private val sent = mutableListOf<Triple<String, String, Map<String, Any?>>>()
    private val available = mutableListOf<Boolean>()
    private var starts = 0
    private val questions = JsQuestions("test.question", 200, { available += it }, { key, id, payload -> sent += Triple(key, id, payload) }, { starts++ })
    private val made = mutableListOf(questions)

    @After fun forgetQuestions() = made.forEach(JsQuestions::forget)

    private fun questions(key: String, waitMillis: Long = 10_000) =
        JsQuestions(key, waitMillis, {}, { _, _, _ -> }, {}).also { made += it }

    @Test fun aQuestionStartsJsWaitsForItsFunctionThenForItsAnswer() = runBlocking {
        val answer = async { questions.ask(mapOf("who" to "me")) }
        yield()
        assertEquals("JS is started if it isn't running", 1, starts)
        assertTrue("Nothing is sent before JS sets its function", sent.isEmpty())
        questions.setJsHasFunction(true)
        while (sent.isEmpty()) yield()
        val (key, id, payload) = sent.single()
        assertEquals("test.question", key)
        assertEquals(mapOf("who" to "me"), payload)
        assertTrue(questions.resolve(id, mapOf("token" to "abc")))
        assertEquals(mapOf("token" to "abc"), answer.await())
        assertFalse("A second answer is ignored", questions.resolve(id, null))
    }

    @Test fun noFunctionFailsAfterTheWait() = runBlocking {
        assertFails("Gave up waiting") { questions.ask(emptyMap()) }
    }

    @Test fun noAnswerFailsAfterTheWait() = runBlocking {
        questions.setJsHasFunction(true)
        assertFails("Gave up waiting") { questions.ask(emptyMap()) }
    }

    @Test fun aJsFailureFailsTheQuestion() = runBlocking {
        questions.setJsHasFunction(true)
        val failed = async { runCatching { questions.ask(emptyMap()) } }
        while (sent.isEmpty()) yield()
        questions.reject(sent.single().second, "backend down")
        assertEquals("JS couldn't answer test.question: backend down", failed.await().exceptionOrNull()?.message)
    }

    @Test fun jsGoingAwayFailsWhatItWasAskedAndWaitsForTheNextJs() = runBlocking {
        questions.setJsHasFunction(true)
        val dropped = async { runCatching { questions.ask(emptyMap()) } }
        while (sent.isEmpty()) yield()
        JsQuestions.jsGone()
        assertEquals("JS went away before it answered test.question.", dropped.await().exceptionOrNull()?.message)
        assertEquals("Made, set, then waiting for the next JS", listOf(true, true, true), available)
        assertFails("Gave up waiting") { questions.ask(emptyMap()) }
    }

    /** The caller's own timeout is the caller's: not a JS failure, and not after Core's 30 s. */
    @Test fun theCallersOwnTimeoutStaysATimeout() = runBlocking {
        val slow = questions("test.slow")
        assertNull("Before JS sets its function", withTimeoutOrNull(50) { slow.ask(emptyMap()) })
        slow.setJsHasFunction(true)
        assertNull("While JS answers", withTimeoutOrNull(50) { slow.ask(emptyMap()) })
        try {
            withTimeout(50) { slow.ask(emptyMap()) }
            fail("Expected the caller's timeout")
        } catch (e: TimeoutCancellationException) {
            // The caller's own timeout, as it set it.
        }
    }

    @Test fun makingTheQuestionsLetsTheSdkWaitForJsAndRemovingTheFunctionDoesNot() {
        assertEquals("Made before JS runs: JS may answer", listOf(true), available)
        questions.setJsHasFunction(false)
        assertEquals(listOf(true, false), available)
    }

    @Test fun questionsAreFoundByKey() {
        assertSame(questions, JsQuestions.find("test.question"))
        assertNull(JsQuestions.find("nobody.asks"))
    }

    /** A second one would never be asked: JS answers the first, and the second's asks time out for no clear reason. */
    @Test fun aSecondQuestionsForAKeyFails() {
        try {
            questions("test.question")
            fail("Expected an IllegalStateException")
        } catch (e: IllegalStateException) {
            assertEquals("JsQuestions for test.question exist already. Make one per key, for the app's life.", e.message)
        }
        assertSame("The first stays", questions, JsQuestions.find("test.question"))
    }

    private suspend fun assertFails(start: String, block: suspend () -> Unit) {
        try {
            block()
            fail("Expected a JsAnswerException")
        } catch (e: JsAnswerException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().startsWith(start))
        }
    }
}

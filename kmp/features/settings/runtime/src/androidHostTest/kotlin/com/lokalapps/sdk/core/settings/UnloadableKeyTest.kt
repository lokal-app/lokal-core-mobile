package com.lokalapps.sdk.core.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** When a Keystore key that won't load counts as gone for good: the rule that decides whether secrets are thrown away. */
class UnloadableKeyTest {
    @Test fun whatTheKeystoreSaysIsTheAnswer() {
        val key = UnloadableKey()
        repeat(10) { assertFalse(key.isGone(Unloadable.Passing)) }
        assertTrue(key.isGone(Unloadable.Gone))
    }

    @Test fun aKeyTheKeystoreSaysNothingAboutIsGoneOnlyAfterEveryTryOfOneOperationFailed() {
        // One read or save is tried once and again after each wait.
        assertEquals(RETRY_WAITS.size + 1, TRIES_OF_ONE_OPERATION)
        val key = UnloadableKey()
        assertFalse(key.isGone(Unloadable.Unknown))
        assertFalse(key.isGone(Unloadable.Unknown))
        assertTrue(key.isGone(Unloadable.Unknown))
        // And it stays gone: the next read or save needn't fail three times again.
        assertTrue(key.isGone(Unloadable.Unknown))
    }

    @Test fun aLoadThatWorksStartsTheCountAgain() {
        val key = UnloadableKey()
        assertFalse(key.isGone(Unloadable.Unknown))
        assertFalse(key.isGone(Unloadable.Unknown))
        key.loaded()
        assertFalse(key.isGone(Unloadable.Unknown))
        assertFalse(key.isGone(Unloadable.Unknown))
        assertTrue(key.isGone(Unloadable.Unknown))
    }

    @Test fun aFailureTheKeystoreCallsPassingDoesNotCount() {
        val key = UnloadableKey()
        assertFalse(key.isGone(Unloadable.Unknown))
        assertFalse(key.isGone(Unloadable.Unknown))
        assertFalse(key.isGone(Unloadable.Passing))
        assertTrue(key.isGone(Unloadable.Unknown))
    }
}

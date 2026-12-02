package com.lokalapps.sdk.core.settings

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(CompilerSettingsApi::class, SettingsToolingApi::class)
class SdkSettingsIsolationTest {
    private val first = "com.example.settings-test"
    private val second = "com.example.settings-test.feature"
    // Keys that would run two stores together if a store and its key were joined into one name.
    private val keys = listOf("feature.enabled", "enabled", ":0:.", ".日本語:💬", " ", "a/b")

    @BeforeTest @AfterTest fun clearStores() {
        SdkSettings.clearFromSdk(first)
        SdkSettings.clearFromSdk(second)
    }

    @Test fun storesWithRelatedNamesHaveIndependentReadsWritesAndRemovals() {
        SdkSettings.setStringFromSdk(first, "feature.enabled", "first")
        SdkSettings.setStringFromSdk(second, "enabled", "second")
        assertEquals("first", SdkSettings.stringFromSdk(first, "feature.enabled"))
        assertEquals("second", SdkSettings.stringFromSdk(second, "enabled"))
        assertNull(SdkSettings.stringFromSdk(first, "enabled"))
        SdkSettings.setStringFromSdk(second, "enabled", null)
        assertNull(SdkSettings.stringFromSdk(second, "enabled"))
        assertEquals("first", SdkSettings.stringFromSdk(first, "feature.enabled"))
    }

    @Test fun anyTextButTheEmptyOneIsAKey() {
        keys.forEachIndexed { index, key -> SdkSettings.setStringFromSdk(first, key, "value $index") }
        keys.forEachIndexed { index, key -> assertEquals("value $index", SdkSettings.stringFromSdk(first, key)) }
        assertEquals(keys.toSet(), SdkSettings.keysFromSdk(first))
        assertFailsWith<IllegalArgumentException> { SdkSettings.setStringFromSdk(first, "", "value") }
        assertFailsWith<IllegalArgumentException> { SdkSettings.stringFromSdk(first, "") }
    }

    @Test fun eachTypeIsSavedReadAndRemoved() {
        SdkSettings.setBooleanFromSdk(first, "boolean", false)
        SdkSettings.setIntFromSdk(first, "int", Int.MIN_VALUE)
        SdkSettings.setLongFromSdk(first, "long", Long.MAX_VALUE)
        SdkSettings.setDoubleFromSdk(first, "double", 0.1)
        assertEquals(false, SdkSettings.booleanFromSdk(first, "boolean"))
        assertEquals(Int.MIN_VALUE, SdkSettings.intFromSdk(first, "int"))
        assertEquals(Long.MAX_VALUE, SdkSettings.longFromSdk(first, "long"))
        assertEquals(0.1, SdkSettings.doubleFromSdk(first, "double"))
        SdkSettings.setBooleanFromSdk(first, "boolean", null)
        SdkSettings.setIntFromSdk(first, "int", null)
        SdkSettings.setLongFromSdk(first, "long", null)
        SdkSettings.setDoubleFromSdk(first, "double", null)
        assertTrue(SdkSettings.keysFromSdk(first).isEmpty())
    }

    /** Every type is text underneath, so a value saved by hand as text before a typed getter existed still reads. */
    @Test fun aTypedGetterReadsTextAndGivesNullForAnotherType() {
        SdkSettings.setStringFromSdk(first, "flag", "true")
        SdkSettings.setStringFromSdk(first, "count", "42")
        assertEquals(true, SdkSettings.booleanFromSdk(first, "flag"))
        assertEquals(42, SdkSettings.intFromSdk(first, "count"))
        assertEquals(42L, SdkSettings.longFromSdk(first, "count"))
        assertEquals(42.0, SdkSettings.doubleFromSdk(first, "count"))
        assertEquals("42", SdkSettings.stringFromSdk(first, "count"))
        assertNull(SdkSettings.booleanFromSdk(first, "count"))
        assertNull(SdkSettings.intFromSdk(first, "flag"))
        assertNull(SdkSettings.booleanFromSdk(first, "missing"))
    }

    @Test fun clearingAStoreLeavesTheOthers() {
        SdkSettings.setStringFromSdk(first, "a", "1")
        SdkSettings.setStringFromSdk(first, "b", "2")
        SdkSettings.setStringFromSdk(second, "a", "other")
        assertEquals(setOf("a", "b"), SdkSettings.keysFromSdk(first))
        SdkSettings.clearFromSdk(first)
        assertTrue(SdkSettings.keysFromSdk(first).isEmpty())
        assertNull(SdkSettings.stringFromSdk(first, "a"))
        assertEquals("other", SdkSettings.stringFromSdk(second, "a"))
        assertEquals(setOf("a"), SdkSettings.keysFromSdk(second))
    }

    @Test fun aNamedStoreIsTheSdksOwn() {
        SdkSettings.setStringFromSdk(first, "a", "1")
        val store = SdkSettings.named(first)
        assertEquals(first, store.name)
        assertEquals("1", store.string("a"))
        store.setLong("b", 2)
        assertEquals(2L, SdkSettings.longFromSdk(first, "b"))
    }

    @Test fun aStoreNameIsLettersDigitsDotsDashesAndUnderscores() {
        listOf("com.example.callingsdk", "app.example.tool", "A-b_c.9", "x".repeat(100)).forEach { SdkSettings.named(it) }
        listOf("", " ", "a b", "a/b", "../a", "a:b", "é", "x".repeat(101)).forEach { name ->
            assertFailsWith<IllegalArgumentException>(name) { SdkSettings.named(name) }
            assertFailsWith<IllegalArgumentException>(name) { SdkSettings.stringFromSdk(name, "key") }
        }
    }

    /** An app has no store. Only a call the producer compiler plugin rewrote, in an SDK's code, reaches one. */
    @Test fun aCallTheProducerPluginDidNotBuildFails() {
        val failure = assertFailsWith<IllegalStateException> { SdkSettings.string("key") }
        assertTrue("producer plugin" in failure.message.orEmpty())
        assertFailsWith<IllegalStateException> { SdkSettings.setBoolean("key", true) }
        assertFailsWith<IllegalStateException> { SdkSettings.keys() }
        assertFailsWith<IllegalStateException> { SdkSettings.clear() }
    }

    /**
     * Where a store is kept on the device: its SharedPreferences file on Android, its UserDefaults suite on iOS. An
     * app update that changed it would lose what its users saved, so a failure here isn't fixed by updating the
     * expected text.
     */
    @Test fun aStoreIsKeptUnderItsPublishedName() {
        assertEquals("lokal.settings.com.example.callingsdk", settingsFile("com.example.callingsdk"))
    }
}

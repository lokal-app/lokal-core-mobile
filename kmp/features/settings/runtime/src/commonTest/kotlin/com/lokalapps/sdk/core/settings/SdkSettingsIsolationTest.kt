package com.lokalapps.sdk.core.settings

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(CompilerSettingsApi::class)
class SdkSettingsIsolationTest {
    private val prefix = "com.lokalapps.sdk.core.settings.isolation-test"
    private val pairs = listOf(
        prefix to "feature.enabled",
        "$prefix.feature" to "enabled",
        "$prefix.a" to "b.c.d",
        "$prefix.a.b" to "c.d",
        "$prefix.a.b.c" to "d",
        "$prefix:0:" to "",
        prefix to ":0:.",
        "$prefix.é🎙" to ".日本語:💬",
        "$prefix.é🎙.日本語" to ":💬",
        "$prefix.generated" to "provider.preference",
        "$prefix.generated.provider" to "preference",
    )

    /**
     * The app's own store, and on Android the name of its SharedPreferences file. An app update that changed it would
     * lose what its users saved, so a failure here isn't fixed by updating the expected text.
     */
    @Test fun theAppsOwnStoreKeepsItsPublishedName() {
        assertEquals("com.lokalapps.sdk.core.settings", UNNAMED_STORE)
    }

    @BeforeTest @AfterTest fun clearFixtureKeys() {
        pairs.forEach { (store, key) -> SdkSettings.named(store).setString(key, null) }
    }

    @Test fun prefixRelatedStoresHaveIndependentReadsWritesAndRemovals() {
        val first = SdkSettings.named(pairs[0].first)
        val second = SdkSettings.named(pairs[1].first)
        val firstKey = pairs[0].second
        val secondKey = pairs[1].second
        first.setString(firstKey, "first")
        second.setString(secondKey, "second")
        assertEquals("first", first.string(firstKey))
        assertEquals("second", second.string(secondKey))
        first.setString(firstKey, "updated first")
        assertEquals("second", second.string(secondKey))
        second.setString(secondKey, null)
        assertNull(second.string(secondKey))
        assertEquals("updated first", first.string(firstKey))
        second.setString(secondKey, "restored second")
        first.setString(firstKey, null)
        assertNull(first.string(firstKey))
        assertEquals("restored second", second.string(secondKey))
    }

    @Test fun emptyKeysDelimitersUnicodeAndSeveralPrefixLengthsStayIndependent() {
        pairs.forEachIndexed { index, (store, key) -> SdkSettings.named(store).setString(key, "value $index") }
        pairs.forEachIndexed { index, (store, key) -> assertEquals("value $index", SdkSettings.named(store).string(key)) }
    }

    @Test fun compilerEntryPointsPreserveGeneratedSdkIdentityIsolation() {
        val (first, firstKey) = pairs[pairs.lastIndex - 1]
        val (second, secondKey) = pairs.last()
        SdkSettings.setStringFromSdk(first, firstKey, "first SDK")
        SdkSettings.setStringFromSdk(second, secondKey, "second SDK")
        assertEquals("first SDK", SdkSettings.stringFromSdk(first, firstKey))
        assertEquals("second SDK", SdkSettings.stringFromSdk(second, secondKey))
    }
}

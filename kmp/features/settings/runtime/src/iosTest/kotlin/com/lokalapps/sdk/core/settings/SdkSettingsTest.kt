package com.lokalapps.sdk.core.settings

import kotlin.test.*

@OptIn(CompilerSettingsApi::class)
class SdkSettingsTest {
    private val calling = "com.example.callingsdk.test"
    private val payment = "com.example.paymentsdk.test"

    @AfterTest fun clear() {
        SdkSettings.setStringFromSdk(calling, "test-key", null)
        SdkSettings.setStringFromSdk(payment, "test-key", null)
        SdkSettings.setString("test-key", null)
    }

    @Test fun aValueIsSavedReadAndRemoved() {
        assertNull(SdkSettings.stringFromSdk(calling, "test-key"))
        SdkSettings.setStringFromSdk(calling, "test-key", "saved-value")
        assertEquals("saved-value", SdkSettings.stringFromSdk(calling, "test-key"))
        assertEquals("saved-value", SdkSettings.named(calling).string("test-key"))
        SdkSettings.setStringFromSdk(calling, "test-key", null)
        assertNull(SdkSettings.stringFromSdk(calling, "test-key"))
    }

    @Test fun eachSdkHasItsOwnStore() {
        SdkSettings.setStringFromSdk(calling, "test-key", "first-value")
        SdkSettings.setStringFromSdk(payment, "test-key", "second-value")
        assertEquals("first-value", SdkSettings.stringFromSdk(calling, "test-key"))
        assertEquals("second-value", SdkSettings.stringFromSdk(payment, "test-key"))
        // Code the producer plugin doesn't build has a store of its own.
        assertNull(SdkSettings.string("test-key"))
    }

    @Test fun aStoreNeedsAName() {
        assertFailsWith<IllegalArgumentException> { SdkSettings.named(" ") }
    }
}

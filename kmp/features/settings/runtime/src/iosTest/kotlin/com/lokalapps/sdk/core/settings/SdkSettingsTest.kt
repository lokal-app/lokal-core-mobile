package com.lokalapps.sdk.core.settings

import kotlin.test.*
import platform.Foundation.NSUserDefaults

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

    /**
     * Where values are kept on the device. An app update that changed these keys would lose what its users saved, so
     * a failure here isn't fixed by updating the expected text.
     */
    @Test fun valuesAreSavedUnderTheirPublishedKeys() {
        val defaults = NSUserDefaults.standardUserDefaults
        SdkSettings.setStringFromSdk(calling, "test-key", "sdk-value")
        SdkSettings.setString("test-key", "app-value")
        val sdkKey = "com.lokalapps.sdk.core.settings:27:com.example.callingsdk.test:8:test-key"
        val appKey = "com.lokalapps.sdk.core.settings:31:com.lokalapps.sdk.core.settings:8:test-key"
        assertEquals("sdk-value", defaults.stringForKey(sdkKey))
        assertEquals("app-value", defaults.stringForKey(appKey))
    }

    @Test fun aStoreNeedsAName() {
        assertFailsWith<IllegalArgumentException> { SdkSettings.named(" ") }
    }
}

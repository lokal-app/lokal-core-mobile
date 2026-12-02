package com.lokalapps.sdk.core.settings

import kotlin.test.*
import platform.Foundation.NSUserDefaults

@OptIn(CompilerSettingsApi::class)
class SdkSettingsTest {
    private val calling = "com.example.callingsdk.test"
    private val suite = "lokal.settings.com.example.callingsdk.test"

    @BeforeTest @AfterTest fun clear() = SdkSettings.clearFromSdk(calling)

    /**
     * A store's values are in the UserDefaults suite of its published name, under their own keys, and not in the
     * app's standard defaults. An app update that moved them would lose what its users saved, so a failure here isn't
     * fixed by updating the expected text.
     */
    @Test fun valuesAreSavedInTheStoresOwnSuite() {
        SdkSettings.setStringFromSdk(calling, "ringtone", "bell")
        SdkSettings.setBooleanFromSdk(calling, "start_on_speaker", true)
        val saved = NSUserDefaults(suiteName = suite)
        assertEquals("bell", saved.stringForKey("ringtone"))
        assertEquals("true", saved.stringForKey("start_on_speaker"))
        assertNull(NSUserDefaults.standardUserDefaults.dictionaryRepresentation()["ringtone"])
    }

    /**
     * A suite also answers from the global domain, which has the system's own keys such as the locale, and from the
     * defaults the app registered. An SDK reads only what it saved.
     */
    @Test fun aKeyTheSdkNeverSavedIsNotAnsweredFromTheAppsOrTheSystemsDefaults() {
        NSUserDefaults.standardUserDefaults.registerDefaults(mapOf<Any?, Any?>("registered_by_the_app" to "host-default"))
        NSUserDefaults.standardUserDefaults.setObject("host-value", "saved_by_the_app")
        try {
            assertNull(SdkSettings.stringFromSdk(calling, "registered_by_the_app"))
            assertNull(SdkSettings.stringFromSdk(calling, "saved_by_the_app"))
            assertNull(SdkSettings.stringFromSdk(calling, "AppleLocale"))
            SdkSettings.setStringFromSdk(calling, "registered_by_the_app", "the SDK's own")
            assertEquals("the SDK's own", SdkSettings.stringFromSdk(calling, "registered_by_the_app"))
            SdkSettings.clearFromSdk(calling)
            assertNull(SdkSettings.stringFromSdk(calling, "registered_by_the_app"))
        } finally {
            NSUserDefaults.standardUserDefaults.removeObjectForKey("saved_by_the_app")
        }
    }

    @Test fun keysAreTheStoresOwnAndNotTheGlobalDomains() {
        assertTrue(SdkSettings.keysFromSdk(calling).isEmpty())
        SdkSettings.setStringFromSdk(calling, "ringtone", "bell")
        assertEquals(setOf("ringtone"), SdkSettings.keysFromSdk(calling))
    }

    @Test fun clearingRemovesTheSuitesValues() {
        SdkSettings.setStringFromSdk(calling, "ringtone", "bell")
        SdkSettings.clearFromSdk(calling)
        assertNull(NSUserDefaults(suiteName = suite).stringForKey("ringtone"))
        assertNull(SdkSettings.stringFromSdk(calling, "ringtone"))
    }
}

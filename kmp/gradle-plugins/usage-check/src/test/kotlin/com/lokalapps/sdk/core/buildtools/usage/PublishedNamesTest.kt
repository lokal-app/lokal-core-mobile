package com.lokalapps.sdk.core.buildtools.usage

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The Gradle property an app sets to choose what the Core API check does. Apps' gradle.properties files are outside
 * this repository, so a failure here isn't fixed by updating the expected text: within a release line the name stays.
 */
class PublishedNamesTest {
    @Test fun theApiCheckPropertyKeepsItsName() {
        assertEquals("lokal.core.apiCheck", API_CHECK_PROPERTY)
    }
}

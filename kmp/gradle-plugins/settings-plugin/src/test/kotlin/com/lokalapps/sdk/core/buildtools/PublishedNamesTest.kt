package com.lokalapps.sdk.core.buildtools

import kotlin.test.Test
import kotlin.test.assertNotNull

/**
 * The ID every app's and SDK's settings script applies Core by. Those scripts are outside this repository, so a
 * failure here isn't fixed by updating the expected text: within a release line the ID stays.
 */
class PublishedNamesTest {
    @Test fun thePluginIsAppliedByItsPublishedId() {
        assertNotNull(javaClass.getResource("/META-INF/gradle-plugins/com.lokalapps.sdk.core.settings.properties"))
    }
}

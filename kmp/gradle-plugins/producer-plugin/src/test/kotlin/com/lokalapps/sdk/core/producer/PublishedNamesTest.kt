package com.lokalapps.sdk.core.producer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import org.gradle.testfixtures.ProjectBuilder

/**
 * The names an SDK's build writes: the plugins' IDs, the build-script blocks, the nickname property and the task its
 * release runs. They aren't in the API file, which holds types, and the builds that use them are outside this
 * repository. A failure here isn't fixed by updating the expected text: within a release line these names stay.
 */
class PublishedNamesTest {
    @Test fun thePluginsAreAppliedByTheirPublishedIds() {
        assertNotNull(javaClass.getResource("/META-INF/gradle-plugins/com.lokalapps.sdk.core.producer.properties"))
        assertNotNull(javaClass.getResource("/META-INF/gradle-plugins/com.lokalapps.sdk.core.logging.properties"))
    }

    @Test fun theRootHasItsLoggingBlockAndItsValidationTask() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("com.lokalapps.sdk.core.producer")
        assertIs<LokalLoggingExtension>(project.extensions.getByName("lokalLogging"))
        assertNotNull(project.tasks.findByName("validateLokalProducer"))
    }

    @Test fun aModulesBlockAndTheNicknamePropertyKeepTheirNames() {
        assertEquals("lokalSdk", SDK_BLOCK)
        assertEquals("sdkNickname", NICKNAME_PROPERTY)
    }
}

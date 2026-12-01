package com.lokalapps.sdk.core.buildtools.usage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OptionalModulesCheckTest {
    private val modules = mapOf("core-permissions-microphone" to listOf("NSMicrophoneUsageDescription"))
    private val microphone = "com.lokalapps.sdk.core:core-permissions-microphone:0.2.0"
    private val microphoneIos = "com.lokalapps.sdk.core:core-permissions-microphone-iosarm64:0.2.0"
    private val graph = mapOf(
        "project :host" to listOf("com.example:notes:1.0", "com.lokalapps.sdk.core:core-runtime:0.2.0"),
        "com.example:notes:1.0" to listOf(microphone),
        microphone to listOf(microphoneIos, "com.lokalapps.sdk.core:core-permissions:0.2.0"),
        "com.lokalapps.sdk.core:core-runtime:0.2.0" to listOf("com.lokalapps.sdk.core:core-permissions:0.2.0"),
    )

    @Test fun `a module nothing listed is found, with what brought it`() {
        val unlisted = unlistedOptionalModules(graph, modules, listed = emptySet())
        assertEquals(mapOf("core-permissions-microphone" to listOf("com.example:notes:1.0")), unlisted)
        val message = unlistedOptionalModulesMessage(unlisted, modules)
        assertTrue(message.startsWith("core-permissions-microphone is in this app through com.example:notes:1.0, but nothing listed it"), message)
        assertTrue(message.contains("didn't add NSMicrophoneUsageDescription to Info.plist"), message)
    }

    @Test fun `a module the host added itself is named as the host's own build script`() {
        val unlisted = unlistedOptionalModules(mapOf("root project :" to listOf(microphone)), modules, listed = emptySet())
        val message = unlistedOptionalModulesMessage(unlisted, modules)
        assertTrue(message.startsWith("core-permissions-microphone is in this app through the host's own build script (root project :)"), message)
    }

    @Test fun `a listed module, or an app without one, is fine`() {
        assertEquals(emptyMap(), unlistedOptionalModules(graph, modules, listed = setOf("core-permissions-microphone")))
        assertEquals(emptyMap(), unlistedOptionalModules(graph.filterKeys { it != "com.example:notes:1.0" }, modules, listed = emptySet()))
    }

    @Test fun `core-permissions itself is not an optional module`() {
        val runtimeOnly = mapOf("project :host" to listOf("com.lokalapps.sdk.core:core-permissions:0.2.0"))
        assertEquals(emptyMap(), unlistedOptionalModules(runtimeOnly, modules, listed = emptySet()))
    }
}

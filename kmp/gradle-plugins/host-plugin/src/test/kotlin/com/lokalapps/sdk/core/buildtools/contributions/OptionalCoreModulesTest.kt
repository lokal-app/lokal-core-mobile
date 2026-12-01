package com.lokalapps.sdk.core.buildtools.contributions

import com.lokalapps.sdk.core.buildtools.CORE_GROUP
import com.lokalapps.sdk.core.buildtools.CommonMainDependency
import com.lokalapps.sdk.core.buildtools.CorePermission
import com.lokalapps.sdk.core.buildtools.InfoPlistEntries
import com.lokalapps.sdk.core.buildtools.ModuleContribution
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OptionalCoreModulesTest {
    private val microphone = CommonMainDependency("$CORE_GROUP:core-permissions-microphone:0.2.0")

    @Test fun `a listed module brings its Info_plist description, from Core`() {
        val required = collectHostRequirements(listOf(ModuleContribution("calling/core", listOf(microphone))))
        assertEquals(listOf("core-permissions-microphone"), required.optionalModules.map { it.artifact })
        assertEquals(setOf("NSMicrophoneUsageDescription"), required.infoPlist.strings.keys)
        assertEquals("core", required.origins.plistStrings["NSMicrophoneUsageDescription"])
    }

    @Test fun `a module's own description wins over Core's`() {
        val own = InfoPlistEntries(strings = mapOf("NSMicrophoneUsageDescription" to "Used for voice calls."))
        val required = collectHostRequirements(listOf(ModuleContribution("calling/core", listOf(microphone, own))))
        assertEquals("Used for voice calls.", required.infoPlist.strings["NSMicrophoneUsageDescription"])
        assertEquals("calling/core", required.origins.plistStrings["NSMicrophoneUsageDescription"])
    }

    @Test fun `SDKs that word a description differently leave it to the app, with each SDK's text`() {
        fun describes(text: String) = InfoPlistEntries(strings = mapOf("NSMicrophoneUsageDescription" to text))
        val required = collectHostRequirements(listOf(
            ModuleContribution("calling/core", listOf(microphone, describes("Used for voice calls."))),
            ModuleContribution("notes/core", listOf(describes("Used to record voice notes."))),
            ModuleContribution("other/core", listOf(describes("Used for voice calls."))),
        ))
        // Not Core's default either: the sync stops the build unless the app wrote its own.
        assertNull(required.infoPlist.strings["NSMicrophoneUsageDescription"])
        assertEquals(
            mapOf("NSMicrophoneUsageDescription" to listOf(
                "calling/core" to "Used for voice calls.", "notes/core" to "Used to record voice notes.", "other/core" to "Used for voice calls.",
            )),
            required.descriptionConflicts,
        )
    }

    @Test fun `SDKs that word a description the same way keep their text`() {
        val same = InfoPlistEntries(strings = mapOf("NSMicrophoneUsageDescription" to "Used for voice calls."))
        val required = collectHostRequirements(listOf(
            ModuleContribution("calling/core", listOf(microphone, same)),
            ModuleContribution("other/core", listOf(same)),
        ))
        assertEquals("Used for voice calls.", required.infoPlist.strings["NSMicrophoneUsageDescription"])
        assertEquals(emptyMap(), required.descriptionConflicts)
    }

    @Test fun `other strings set to different values still fail the build`() {
        assertFailsWith<IllegalArgumentException> {
            collectHostRequirements(listOf(
                ModuleContribution("a/core", listOf(InfoPlistEntries(strings = mapOf("LokalExampleKey" to "one")))),
                ModuleContribution("b/core", listOf(InfoPlistEntries(strings = mapOf("LokalExampleKey" to "two")))),
            ))
        }
    }

    @Test fun `an app without the module gets no description and nothing to install`() {
        val required = collectHostRequirements(listOf(ModuleContribution("payment/core", listOf(CommonMainDependency("$CORE_GROUP:core-runtime:0.2.0")))))
        assertEquals(emptyList(), required.optionalModules)
        assertEquals(emptyMap(), required.infoPlist.strings)
    }

    @Test fun `the installer calls each listed module's install, or nothing`() {
        val source = lokalCoreModulesSource(listOf("com.lokalapps.sdk.core.permissions.microphone.MicrophonePermission"))
        assertTrue(source.contains("package com.lokalapps.sdk.core.host\n"), source)
        assertTrue(source.contains("public object LokalCoreModules {"), source)
        assertTrue(source.contains("        com.lokalapps.sdk.core.permissions.microphone.MicrophonePermission.install()\n"), source)
        assertTrue(lokalCoreModulesSource(emptyList()).contains("    public fun install() {}\n"))
    }

    @Test fun `the app's own corePermissions list each module, like an SDK`() {
        assertEquals(emptyList(), corePermissionContributions(emptySet(), "0.2.0"))
        val contribution = corePermissionContributions(setOf(CorePermission.MICROPHONE), "0.2.0").single()
        assertEquals("core-permissions/app", contribution.id)
        val required = collectHostRequirements(listOf(contribution))
        assertEquals(listOf("core-permissions-microphone"), required.optionalModules.map { it.artifact })
        assertEquals("core", required.origins.plistStrings["NSMicrophoneUsageDescription"])
    }

    @Test fun `every CorePermission names a catalogued module`() {
        CorePermission.values().forEach { permission ->
            assertTrue(optionalCoreModules.any { it.artifact == permission.artifact }, permission.name)
        }
    }

    @Test fun `every catalogued module is in Core's group and has an installer`() {
        optionalCoreModules.forEach { module ->
            assertTrue(module.artifact.startsWith("core-"), module.artifact)
            assertTrue(module.installer.startsWith("com.lokalapps.sdk.core."), module.installer)
            assertEquals(module, CommonMainDependency("$CORE_GROUP:${module.artifact}:1.0.0").optionalCoreModule())
        }
    }
}

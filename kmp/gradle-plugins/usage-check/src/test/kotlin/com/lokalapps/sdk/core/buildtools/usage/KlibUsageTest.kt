package com.lokalapps.sdk.core.buildtools.usage

import kotlin.test.Test
import kotlin.test.assertEquals

class KlibUsageTest {
    private val coreAbi = KlibSignatures.ofAbi(
        """
        // Rendering settings:
        // - Signature version: 2

        // Library unique name: <com.lokalapps.sdk.core:core-app>
        final enum class com.lokalapps.sdk.core.app/PermissionState : kotlin/Enum<com.lokalapps.sdk.core.app/PermissionState> { // com.lokalapps.sdk.core.app/PermissionState|null[0]
            enum entry GRANTED // com.lokalapps.sdk.core.app/PermissionState.GRANTED|null[0]
        }
        final object com.lokalapps.sdk.core.app/Permissions { // com.lokalapps.sdk.core.app/Permissions|null[0]
            final val version // com.lokalapps.sdk.core.app/Permissions.version|{}version[0]
                final fun <get-version>(): kotlin/Int // com.lokalapps.sdk.core.app/Permissions.version.<get-version>|<get-version>(){}[0]
            final suspend fun request(com.lokalapps.sdk.core.app/Permission): com.lokalapps.sdk.core.app/PermissionState // com.lokalapps.sdk.core.app/Permissions.request|request(com.lokalapps.sdk.core.app.Permission){}[0]
        }
        open class <#A: kotlin/Any?> com.lokalapps.sdk.core.app/Base : com.lokalapps.sdk.core.app/Named, kotlin/Comparable<#A> { // com.lokalapps.sdk.core.app/Base|null[0]
            final fun base(#A) // com.lokalapps.sdk.core.app/Base.base|base(1:0){}[0]
        }
        abstract interface com.lokalapps.sdk.core.app/Named { // com.lokalapps.sdk.core.app/Named|null[0]
            open fun named(): kotlin/String // com.lokalapps.sdk.core.app/Named.named|named(){}[0]
        }
        final class com.lokalapps.sdk.core.app/Child : com.lokalapps.sdk.core.app/Base<kotlin/String> { // com.lokalapps.sdk.core.app/Child|null[0]
            constructor <init>() // com.lokalapps.sdk.core.app/Child.<init>|<init>(){}[0]
        }
        final class com.lokalapps.sdk.core.app/Plain { // com.lokalapps.sdk.core.app/Plain|null[0]
        }
        final fun com.lokalapps.sdk.core.app/topLevel(): kotlin/Unit // com.lokalapps.sdk.core.app/topLevel|topLevel(){}[0]
        """.trimIndent(),
    )

    private fun check(vararg imported: String) = missingCoreSignatures(
        listOf(coreAbi),
        mapOf("com.example:sdk-iosarm64:1.0" to KlibSignatures.ofIrSignatures(
            "// Declared signatures: 1\ncom.example/Sdk|null[0]\n\n// Imported signatures: ${imported.size}\n" + imported.joinToString("\n"),
        )),
    ).map { it.declaration }

    @Test fun `the two lists of a signature dump are told apart`() {
        val signatures = KlibSignatures.ofIrSignatures("// Declared signatures: 2\na/A|null[0]\na/A.a|a(){}[0]\n\n// Imported signatures: 1\nb/B|null[0]\n")
        assertEquals(setOf("a/A|null[0]", "a/A.a|a(){}[0]"), signatures.declared)
        assertEquals(setOf("b/B|null[0]"), signatures.imported)
    }

    @Test fun `an ABI dump gives each declaration and each class's supertypes without their type arguments`() {
        assertEquals(listOf("kotlin/Enum"), coreAbi.supertypes["com.lokalapps.sdk.core.app/PermissionState"])
        assertEquals(listOf("com.lokalapps.sdk.core.app/Named", "kotlin/Comparable"), coreAbi.supertypes["com.lokalapps.sdk.core.app/Base"])
        assertEquals(emptyList(), coreAbi.supertypes["com.lokalapps.sdk.core.app/Plain"])
        assertEquals(true, "com.lokalapps.sdk.core.app/Permissions.version.<get-version>|<get-version>(){}[0]" in coreAbi.declared)
    }

    @Test fun `what Core declares is found, and what other libraries declare isn't looked at`() {
        assertEquals(emptyList(), check(
            "com.lokalapps.sdk.core.app/Permissions|null[0]",
            "com.lokalapps.sdk.core.app/Permissions.request|request(com.lokalapps.sdk.core.app.Permission){}[0]",
            "com.lokalapps.sdk.core.app/topLevel|topLevel(){}[0]",
            "kotlinx.coroutines/delay|delay(kotlin.Long){}[0]",
            "com.lokalapps.sdk.corelike/Other|null[0]",
        ))
    }

    @Test fun `a removed function, property and top-level function are reported in readable form`() {
        assertEquals(
            listOf(
                "com.lokalapps.sdk.core.app.Permissions.level",
                "com.lokalapps.sdk.core.app.Permissions.state(Permission, Continuation)",
                "com.lokalapps.sdk.core.app.gone()",
            ),
            check(
                "com.lokalapps.sdk.core.app/Permissions.state|state(com.lokalapps.sdk.core.app.Permission;kotlin.coroutines.Continuation<kotlin.Any>){}[0]",
                "com.lokalapps.sdk.core.app/Permissions.level|{}level[0]",
                "com.lokalapps.sdk.core.app/Permissions.level.<get-level>|<get-level>(){}[0]",
                "com.lokalapps.sdk.core.app/gone|gone(){}[0]",
            ),
        )
    }

    @Test fun `a removed class is reported once, not once for each of its members`() {
        assertEquals(
            listOf("com.lokalapps.sdk.core.logging.Log"),
            check("com.lokalapps.sdk.core.logging/Log|null[0]", "com.lokalapps.sdk.core.logging/Log.info|info(kotlin.String){}[0]"),
        )
    }

    @Test fun `an inherited member is found on a Core supertype, on Any, or assumed on a supertype outside the app's libraries`() {
        assertEquals(emptyList(), check(
            "com.lokalapps.sdk.core.app/Child.base|base(kotlin.String){}[0]",
            "com.lokalapps.sdk.core.app/Child.named|named(){}[0]",
            "com.lokalapps.sdk.core.app/Plain.toString|toString(){}[0]",
            "com.lokalapps.sdk.core.app/PermissionState.name|{}name[0]",
            "com.lokalapps.sdk.core.app/PermissionState.name.<get-name>|<get-name>(){}[0]",
            "com.lokalapps.sdk.core.app/Child.compareTo|compareTo(kotlin.String){}[0]",
        ))
    }

    @Test fun `a member no supertype has is reported when every supertype is known`() {
        assertEquals(
            listOf("com.lokalapps.sdk.core.app.Named.gone()", "com.lokalapps.sdk.core.app.Plain.gone()"),
            check("com.lokalapps.sdk.core.app/Plain.gone|gone(){}[0]", "com.lokalapps.sdk.core.app/Named.gone|gone(){}[0]"),
        )
    }
}

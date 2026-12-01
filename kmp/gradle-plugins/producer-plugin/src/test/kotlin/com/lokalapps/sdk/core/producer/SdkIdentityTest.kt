package com.lokalapps.sdk.core.producer

import kotlin.test.*
import org.gradle.testfixtures.ProjectBuilder

class SdkIdentityTest {
    @Test fun derivesDefaultsAndAcceptsExactCustomNickname() {
        assertEquals("payment", resolveSdkIdentity("com.lokalapps.paymentsdk", null, ":shared").nickname)
        assertEquals("calling", resolveSdkIdentity("com.lokalapps.callingSDK", null, ":core").nickname)
        assertEquals("core", resolveSdkIdentity("com.lokalapps.sdk.core", null, ":core").nickname)
        assertEquals("Payments V2", resolveSdkIdentity("com.example.paymentsdk", "Payments V2", ":shared").nickname)
    }
    @Test fun rejectsAmbiguousOrUnsafeNamesInsteadOfTreatingBlankAsDisabled() {
        listOf("", " ", "[payment]", "payment\n", " payment", "x".repeat(65)).forEach {
            assertFailsWith<IllegalArgumentException> { resolveSdkIdentity("com.example.paymentsdk", it, ":shared") }
        }
        listOf("", "unspecified", "com..example", "com/example", "com.example.sdk").forEach {
            assertFailsWith<IllegalArgumentException> { resolveSdkIdentity(it, null, ":shared") }
        }
    }
    @Test fun distinctModulePathsCannotProduceTheSameMetadataPackage() {
        assertNotEquals(resolveSdkIdentity("com.example.sdkcore", null, ":foo-bar").metadataPackage,
            resolveSdkIdentity("com.example.sdkcore", null, ":foo_bar").metadataPackage)
    }
    @Test fun generatesReusableMetadataAndEscapesKotlinLiterals() {
        val project = ProjectBuilder.builder().build()
        val task = project.tasks.create("generateInfo", GenerateSdkInfo::class.java)
        task.sdkId.set("com.example.paymentsdk"); task.nickname.set("pay\"\\${'$'}ments")
        task.modulePath.set(":gateways:example"); task.packageName.set("com.example.metadata"); task.version.set("1.2.3")
        task.outputDirectory.set(project.layout.buildDirectory.dir("generated/test"))
        task.generate()
        val text = task.outputDirectory.get().file("com/example/metadata/SdkInfo.kt").asFile.readText()
        assertTrue(text.contains("public object PaymentGatewaysExampleSdkInfo"))
        assertTrue(text.contains("public typealias SdkInfo = PaymentGatewaysExampleSdkInfo"))
        // Explicitly public, so SDKs using explicit API mode compile.
        assertTrue(text.contains("public val identity: SdkIdentity"))
        assertTrue(text.contains("SdkIdentity(\"com.example.paymentsdk\", "))
        assertTrue(text.contains(literal("pay\"\\${'$'}ments")))
        assertTrue(text.contains("val module: String = \":gateways:example\""))
        assertTrue(text.contains("public val version: String = \"1.2.3\""))
    }
}

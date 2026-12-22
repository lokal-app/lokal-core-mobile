package com.lokalapps.sdk.core.buildtools

import org.gradle.testfixtures.ProjectBuilder
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StrictLinkageTest {
    @Test
    fun `only release binaries stop the link on a missing symbol, those declared later too`() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        val target = project.extensions.getByType(KotlinMultiplatformExtension::class.java).iosSimulatorArm64()
        target.binaries.framework { baseName = "Host" }
        failOnMissingSymbols(target)
        target.binaries.framework("later") { baseName = "Later" }

        val strict = target.binaries.groupBy({ it.buildType }) { STRICT_LINKAGE in it.freeCompilerArgs }
        assertEquals(setOf(NativeBuildType.DEBUG, NativeBuildType.RELEASE), strict.keys)
        assertEquals(2, strict.getValue(NativeBuildType.RELEASE).size)
        assertTrue(strict.getValue(NativeBuildType.RELEASE).all { it })
        assertTrue(strict.getValue(NativeBuildType.DEBUG).none { it })
    }
}

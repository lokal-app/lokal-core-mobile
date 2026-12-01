package com.lokalapps.sdk.core.buildtools.spm

import kotlin.test.Test
import kotlin.test.assertEquals

class KotlinXCFrameworkStagingTest {

    @Test
    fun `root project stage task path has one leading colon`() {
        assertEquals(
            ":lokalStageKotlinXCFramework",
            kotlinXCFrameworkStageTaskPath(":"),
        )
    }

    @Test
    fun `subproject stage task path retains its project prefix`() {
        assertEquals(
            ":app:lokalStageKotlinXCFramework",
            kotlinXCFrameworkStageTaskPath(":app"),
        )
    }

    @Test
    fun `nested subproject stage task path retains its full project prefix`() {
        assertEquals(
            ":features:ios:lokalStageKotlinXCFramework",
            kotlinXCFrameworkStageTaskPath(":features:ios"),
        )
    }
}

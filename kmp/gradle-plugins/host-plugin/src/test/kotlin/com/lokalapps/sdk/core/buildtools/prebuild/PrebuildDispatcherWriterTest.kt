package com.lokalapps.sdk.core.buildtools.prebuild

import com.lokalapps.sdk.core.buildtools.PrebuildStep

import kotlin.test.Test
import kotlin.test.assertEquals

class PrebuildDispatcherWriterTest {

    @Test
    fun `mixed-case duplicate names are reported in sorted canonical form`() {
        assertEquals(
            listOf("alpha", "zulu"),
            duplicatePrebuildStepNames(
                listOf(
                    PrebuildStep(name = "Zulu", script = "true"),
                    PrebuildStep(name = "Alpha", script = "true"),
                    PrebuildStep(name = "zULU", script = "true"),
                    PrebuildStep(name = "ALPHA", script = "true"),
                    PrebuildStep(name = "Unique", script = "true"),
                ),
            ),
        )
    }
}

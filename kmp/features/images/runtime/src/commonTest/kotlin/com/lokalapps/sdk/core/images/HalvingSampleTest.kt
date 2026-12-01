package com.lokalapps.sdk.core.images

import kotlin.test.Test
import kotlin.test.assertEquals

class HalvingSampleTest {
    @Test fun aSmallImageIsntScaled() {
        assertEquals(1, halvingSample(200, 100, 256))
        assertEquals(1, halvingSample(256, 256, 256))
    }

    @Test fun aSquareImageIsHalvedUntilItFits() {
        assertEquals(4, halvingSample(1024, 1024, 256))
        assertEquals(8, halvingSample(2048, 2000, 256))
    }

    /** CALL-103: bounding only the smaller side left this photo 4000 pixels wide. */
    @Test fun aLongImageIsBoundedByItsLargerSide() {
        assertEquals(16, halvingSample(4000, 300, 256))
        assertEquals(16, halvingSample(300, 4000, 256))
    }

    @Test fun aSideJustOverTheSizeIsHalvedAgain() {
        // 513 halved is 256.5, which a decoder may round up to 257.
        assertEquals(4, halvingSample(513, 10, 256))
    }
}

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.lokalapps.sdk.core.images

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.UIKit.UIColor
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImagePNGRepresentation
import platform.UIKit.UIRectFill
import platform.posix.memcpy

class IosDecodeTest {
    @Test fun aLongImageIsScaledByItsLargerSide() {
        val image = assertNotNull(PlatformImages.decode(png(1000, 100), 256))
        val pixels = assertNotNull(image.CGImage)
        assertEquals(250uL, CGImageGetWidth(pixels))
        assertEquals(25uL, CGImageGetHeight(pixels))
    }

    @Test fun aSmallImageKeepsItsSize() {
        val pixels = assertNotNull(PlatformImages.decode(png(40, 30), 256)?.CGImage)
        assertEquals(40uL, CGImageGetWidth(pixels))
        assertEquals(30uL, CGImageGetHeight(pixels))
    }

    @Test fun bytesThatArentAnImageGiveNothing() {
        assertNull(PlatformImages.decode("image".encodeToByteArray(), 256))
        assertNull(PlatformImages.decode(ByteArray(0), 256))
    }

    @Test fun aDecodedImageIsKept() {
        val image = assertNotNull(PlatformImages.decode(png(40, 30), 256))
        PlatformImages.cache("test key", image)
        assertEquals(image, PlatformImages.cached("test key"))
        assertEquals("40x30", PlatformImages.describe(image))
    }
}

/** A plain PNG, [width] by [height] pixels. */
private fun png(width: Int, height: Int): ByteArray {
    val format = UIGraphicsImageRendererFormat().apply { scale = 1.0 }
    val renderer = UIGraphicsImageRenderer(size = CGSizeMake(width.toDouble(), height.toDouble()), format = format)
    val image = renderer.imageWithActions {
        UIColor.redColor.setFill()
        UIRectFill(CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()))
    }
    val data = assertNotNull(UIImagePNGRepresentation(image))
    return ByteArray(data.length.toInt()).apply { usePinned { memcpy(it.addressOf(0), data.bytes, data.length) } }
}

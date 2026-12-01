@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.lokalapps.sdk.core.images

import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFNumberGetValue
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.kCFBooleanFalse
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFNumberIntType
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGImageGetBytesPerRow
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRelease
import platform.Foundation.NSCache
import platform.ImageIO.CGImageSourceCopyPropertiesAtIndex
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.kCGImagePropertyPixelHeight
import platform.ImageIO.kCGImagePropertyPixelWidth
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceCreateThumbnailWithTransform
import platform.ImageIO.kCGImageSourceShouldCache
import platform.ImageIO.kCGImageSourceShouldCacheImmediately
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize
import platform.UIKit.UIImage
import platform.UIKit.UIImageOrientation

actual typealias PlatformImage = UIImage

internal actual object PlatformImages {
    /** NSCache also lets go of images when the system runs low on memory. */
    private val cache = NSCache().apply { totalCostLimit = CACHE_BYTES.convert() }

    /** Decodes through ImageIO's thumbnail, as Nuke and SDWebImage do: only the scaled image is ever in memory. */
    actual fun decode(bytes: ByteArray, maxSize: Int): PlatformImage? {
        if (bytes.isEmpty()) return null
        val data = bytes.usePinned { CFDataCreate(null, it.addressOf(0).reinterpret(), bytes.size.convert()) } ?: return null
        val sourceOptions = cfOptions(kCGImageSourceShouldCache to false)
        val source = CGImageSourceCreateWithData(data, sourceOptions)
        CFRelease(sourceOptions)
        CFRelease(data)
        source ?: return null
        try {
            val properties = CGImageSourceCopyPropertiesAtIndex(source, 0u, null) ?: return null
            val width = intValue(properties, kCGImagePropertyPixelWidth)
            val height = intValue(properties, kCGImagePropertyPixelHeight)
            CFRelease(properties)
            if (width == null || height == null || width <= 0 || height <= 0) return null

            val larger = maxOf(width, height)
            val sample = halvingSample(width, height, maxSize)
            val thumbnailOptions = cfOptions(
                kCGImageSourceCreateThumbnailFromImageAlways to true,
                // Decodes now, on this thread, rather than later on the main thread when it's drawn.
                kCGImageSourceShouldCacheImmediately to true,
                kCGImageSourceCreateThumbnailWithTransform to true,
                kCGImageSourceThumbnailMaxPixelSize to (larger + sample - 1) / sample,
            )
            val thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0u, thumbnailOptions)
            CFRelease(thumbnailOptions)
            thumbnail ?: return null
            // The transform above already turned the pixels upright, so the image mustn't turn them again.
            return UIImage.imageWithCGImage(thumbnail, scale = 1.0, orientation = UIImageOrientation.UIImageOrientationUp)
                .also { CGImageRelease(thumbnail) }
        } finally {
            CFRelease(source)
        }
    }

    actual fun cached(key: String): PlatformImage? = cache.objectForKey(key) as? UIImage

    actual fun cache(key: String, image: PlatformImage) {
        val cgImage = image.CGImage ?: return
        val cost = CGImageGetBytesPerRow(cgImage) * CGImageGetHeight(cgImage)
        if (cost <= MAX_CACHED_IMAGE_BYTES.convert()) cache.setObject(image, forKey = key, cost = cost)
    }

    actual fun describe(image: PlatformImage): String =
        image.CGImage?.let { "${CGImageGetWidth(it)}x${CGImageGetHeight(it)}" } ?: "no pixels"
}

/** A CF dictionary of ImageIO options: each value true, false or a whole number. The caller releases it. */
private fun cfOptions(vararg options: Pair<CFStringRef?, Any>): CFDictionaryRef? = memScoped {
    val dictionary = CFDictionaryCreateMutable(null, options.size.convert(), kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
    options.forEach { (key, value) ->
        when (value) {
            is Boolean -> CFDictionarySetValue(dictionary, key, if (value) kCFBooleanTrue else kCFBooleanFalse)
            is Int -> {
                val number = alloc<IntVar>().apply { this.value = value }
                val cfNumber = CFNumberCreate(null, kCFNumberIntType, number.ptr)
                CFDictionarySetValue(dictionary, key, cfNumber)
                CFRelease(cfNumber)
            }
            else -> error("unsupported option $value")
        }
    }
    dictionary
}

private fun intValue(dictionary: CFDictionaryRef, key: CFStringRef?): Int? = memScoped {
    val number = CFDictionaryGetValue(dictionary, key) ?: return@memScoped null
    val result = alloc<IntVar>()
    if (CFNumberGetValue(number.reinterpret(), kCFNumberIntType, result.ptr)) result.value else null
}

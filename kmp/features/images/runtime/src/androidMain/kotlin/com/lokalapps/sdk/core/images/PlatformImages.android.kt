package com.lokalapps.sdk.core.images

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.lokalapps.sdk.core.app.HostApp

actual typealias PlatformImage = Bitmap

internal actual object PlatformImages {
    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    init {
        // Coil does the same: a backgrounded app low on memory lets go of its images first.
        HostApp.application?.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                @Suppress("DEPRECATION") // Still sent on older Androids; newer ones send UI_HIDDEN and stop there.
                if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) cache.evictAll()
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = cache.evictAll()
        })
    }

    actual fun decode(bytes: ByteArray, maxSize: Int): PlatformImage? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = halvingSample(bounds.outWidth, bounds.outHeight, maxSize) }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    actual fun cached(key: String): PlatformImage? = cache[key]

    actual fun cache(key: String, image: PlatformImage) {
        if (image.allocationByteCount <= MAX_CACHED_IMAGE_BYTES) cache.put(key, image)
    }

    actual fun describe(image: PlatformImage): String = "${image.width}x${image.height}"
}

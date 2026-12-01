package com.lokalapps.sdk.core.images

import com.lokalapps.sdk.core.logging.Log
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A decoded image: `android.graphics.Bitmap` on Android, `UIImage` on iOS. */
expect class PlatformImage

/**
 * Small images from the web, such as a caller's photo or a payment app's logo, for an SDK to show natively.
 *
 * Only https links load, and only from public addresses: a link to a local or private address fails, and
 * redirects aren't followed. Images are scaled down by halves until their larger side fits, and the last few are
 * kept in memory, shared by every SDK. Any thread.
 */
object RemoteImages {
    /**
     * [url]'s image, scaled down until its larger side is at most [maxSize] pixels. Null if the link isn't allowed,
     * the download fails, is over [maxBytes] or takes over [timeout] in all, or it isn't an image. Each failure is
     * logged with its reason.
     *
     * Loads of the same image at once share one download, under the first one's limits. A cancel stops the
     * download at once when no other load is waiting for it.
     */
    suspend fun load(
        url: String,
        maxSize: Int,
        maxBytes: Int = DEFAULT_MAX_BYTES,
        timeout: Duration = DEFAULT_TIMEOUT,
    ): PlatformImage? {
        val key = cacheKey(url, maxSize)
        PlatformImages.cached(key)?.let { return it }
        val shared = lock.withLock {
            inFlight.getOrPut(key) { SharedLoad(loads.async { fetch(url, key, maxSize, maxBytes, timeout) }) }
                .also { it.waiters++ }
        }
        try {
            return shared.image.await()
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    if (--shared.waiters == 0) {
                        if (inFlight[key] === shared) inFlight.remove(key)
                        shared.image.cancel()
                    }
                }
            }
        }
    }

    /** [url]'s image at [maxSize] if it's in memory already, else null. Never downloads. */
    fun cached(url: String, maxSize: Int): PlatformImage? = PlatformImages.cached(cacheKey(url, maxSize))

    const val DEFAULT_MAX_BYTES = 1024 * 1024
    val DEFAULT_TIMEOUT = 5.seconds

    private class SharedLoad(val image: Deferred<PlatformImage?>) {
        var waiters = 0
    }

    private val lock = Mutex()
    private val inFlight = mutableMapOf<String, SharedLoad>()

    /** Shared downloads run here, apart from any one caller, and stop when no caller waits. */
    private val loads = CoroutineScope(SupervisorJob() + ioDispatcher)

    private suspend fun fetch(url: String, key: String, maxSize: Int, maxBytes: Int, timeout: Duration): PlatformImage? =
        try {
            if (maxSize <= 0 || maxBytes <= 0 || !timeout.isPositive()) {
                throw ImageLoadException("bad limits, maxSize=$maxSize maxBytes=$maxBytes timeout=$timeout")
            }
            val bytes = download(url, maxBytes, timeout)
            val image = PlatformImages.decode(bytes, maxSize) ?: throw ImageLoadException("not an image, ${bytes.size} bytes")
            PlatformImages.cache(key, image)
            Log.d { "Image loaded: ${PlatformImages.describe(image)}, ${bytes.size} bytes, url=$url" }
            image
        } catch (e: TimeoutCancellationException) {
            // A cancel, when every caller left, wins over this load's timeout.
            currentCoroutineContext().ensureActive()
            null.also { Log.w { "Image not loaded: over $timeout, url=$url" } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null.also { Log.w { "Image not loaded: ${e.message}, url=$url" } }
        }
}

/** The scale for decoding: halved until the larger side, rounded up, is at most [maxSize]. */
internal fun halvingSample(width: Int, height: Int, maxSize: Int): Int {
    val larger = maxOf(width, height)
    var sample = 1
    while ((larger + sample - 1) / sample > maxSize) sample *= 2
    return sample
}

/** The memory cache's limit, shared by every SDK. Photos and logos are small once scaled. */
internal const val CACHE_BYTES = 8 * 1024 * 1024

/** A larger image isn't kept, so one image can't empty the cache. Nuke does the same. */
internal const val MAX_CACHED_IMAGE_BYTES = CACHE_BYTES / 8

private fun cacheKey(url: String, maxSize: Int) = "$maxSize $url"

/** Decoding and the memory cache, per platform. */
internal expect object PlatformImages {
    /** [bytes] decoded, scaled by [halvingSample]. Null if they aren't an image. Blocking. */
    fun decode(bytes: ByteArray, maxSize: Int): PlatformImage?
    fun cached(key: String): PlatformImage?
    /** Keeps [image], unless it's over [MAX_CACHED_IMAGE_BYTES]. */
    fun cache(key: String, image: PlatformImage)
    /** Width and height, for the log. */
    fun describe(image: PlatformImage): String
}

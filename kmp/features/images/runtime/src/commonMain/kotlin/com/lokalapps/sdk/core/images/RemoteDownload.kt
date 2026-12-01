package com.lokalapps.sdk.core.images

import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Why a load failed, in words for the log. */
internal class ImageLoadException(message: String, val tryNextAddress: Boolean = false) : Exception(message)

/**
 * One HTTPS exchange with one checked address: connect, TLS for the link's host, send, and read the whole
 * response, up to `maxBodyBytes` plus the headers. [run] blocks, so [abort] may come from another thread at any
 * time, and makes a blocked [run] end at once. [close] comes last.
 */
internal interface PinnedExchange {
    fun run(request: ByteArray, maxBodyBytes: Int): ByteArray
    fun abort()
    fun close()
}

/** Where blocking network work and decoding run. */
internal expect val ioDispatcher: CoroutineDispatcher

/** An exchange with [address], not connected yet. */
internal expect fun platformExchange(target: RemoteTarget, address: ByteArray): PinnedExchange

/** Opens exchanges. Tests swap it for a fake. */
internal var openExchange: (RemoteTarget, ByteArray) -> PinnedExchange = ::platformExchange

/**
 * Downloads [url]'s body: at most [maxBytes], within [timeout] in all, lookup included. Tries each checked address
 * until one answers. Throws [ImageLoadException] saying why it failed, or `TimeoutCancellationException`.
 */
internal suspend fun download(url: String, maxBytes: Int, timeout: Duration): ByteArray = withTimeout(timeout) {
    val target = parseHttpsUrl(url) ?: throw ImageLoadException("not a valid https link")
    val request = httpRequest(target)
    var failure: ImageLoadException? = null
    for (address in checkedAddresses(target)) {
        try {
            return@withTimeout httpBody(exchange(target, address, request, maxBytes), maxBytes)
        } catch (e: ImageLoadException) {
            if (!e.tryNextAddress) throw e
            failure = e
        }
    }
    throw failure ?: ImageLoadException("no address answered")
}

/**
 * Runs one exchange off the caller's thread. A blocked read doesn't see cancellation, so a cancel or the timeout
 * aborts the exchange, which closes its socket and ends the read at once.
 */
internal suspend fun exchange(target: RemoteTarget, address: ByteArray, request: ByteArray, maxBodyBytes: Int): ByteArray =
    coroutineScope {
        val exchange = openExchange(target, address)
        // Started here at once, so it's waiting even when the cancel comes before the exchange starts.
        val aborter = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                exchange.abort()
            }
        }
        try {
            withContext(ioDispatcher) {
                try {
                    exchange.run(request, maxBodyBytes)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A read ended by the aborter is the timeout or a cancel, not a failure.
                    ensureActive()
                    if (e is ImageLoadException) throw e
                    throw ImageLoadException("${addressText(address)} failed: $e", tryNextAddress = true)
                }
            }
        } finally {
            // The exchange has returned and the aborter is done, so nothing uses the socket any more.
            withContext(NonCancellable) { aborter.cancelAndJoin() }
            exchange.close()
        }
    }

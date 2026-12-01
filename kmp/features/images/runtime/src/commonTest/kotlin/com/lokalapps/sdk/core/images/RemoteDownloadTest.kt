package com.lokalapps.sdk.core.images

import kotlin.concurrent.Volatile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

class RemoteDownloadTest {
    private val realResolver = resolveAddresses
    private val realOpen = openExchange
    private val opened = mutableListOf<FakeExchange>()

    @AfterTest fun restore() {
        resolveAddresses = realResolver
        openExchange = realOpen
    }

    private fun fake(behavior: FakeExchange.(maxBodyBytes: Int) -> ByteArray) {
        resolveAddresses = { listOf(PUBLIC) }
        openExchange = { _, address -> FakeExchange(address, behavior).also { opened += it } }
    }

    @Test fun aStalledExchangeIsAbortedAtTheTimeout() = runTest {
        fake { blockUntilAborted() }
        val started = TimeSource.Monotonic.markNow()
        withContext(Dispatchers.Default) {
            assertFailsWith<TimeoutCancellationException> { download(URL, 1000, 200.milliseconds) }
        }
        assertTrue(started.elapsedNow() < 2.seconds)
        assertTrue(opened.single().aborted)
        assertTrue(opened.single().closed)
    }

    @Test fun aCancelAbortsTheExchange() = runTest {
        fake { blockUntilAborted() }
        withContext(Dispatchers.Default) {
            val load = launch { download(URL, 1000, 10.seconds) }
            waitUntil { opened.singleOrNull()?.started == true }
            load.cancel()
            load.join()
        }
        assertTrue(opened.single().aborted)
        assertTrue(opened.single().closed)
    }

    @Test fun aHungLookupEndsAtTheTimeout() = runTest {
        val released = Flag()
        resolveAddresses = {
            while (!released.on) sleepBriefly()
            listOf(PUBLIC)
        }
        val started = TimeSource.Monotonic.markNow()
        try {
            withContext(Dispatchers.Default) {
                assertFailsWith<TimeoutCancellationException> { download(URL, 1000, 200.milliseconds) }
            }
            assertTrue(started.elapsedNow() < 2.seconds)
        } finally {
            released.on = true
        }
    }

    @Test fun anEndlessBodyStopsAtTheLimit() = runTest {
        fake {
            readBoundedResponse(it) { buffer ->
                buffer.fill(1)
                buffer.size
            }
        }
        val failure = withContext(Dispatchers.Default) { assertFailsWith<ImageLoadException> { download(URL, 1000, 5.seconds) } }
        assertEquals("over 1000 bytes", failure.message)
    }

    @Test fun aFailedConnectionTriesTheNextAddress() = runTest {
        resolveAddresses = { listOf(PUBLIC, OTHER_PUBLIC) }
        openExchange = { _, address ->
            FakeExchange(address) {
                if (address.contentEquals(PUBLIC)) error("connection refused") else response("200 OK", "Content-Length: 5", "image")
            }.also { opened += it }
        }
        val body = withContext(Dispatchers.Default) { download(URL, 1000, 5.seconds) }
        assertContentEquals("image".encodeToByteArray(), body)
        assertEquals(2, opened.size)
    }

    @Test fun anHttpErrorDoesntTryAnotherAddress() = runTest {
        resolveAddresses = { listOf(PUBLIC, OTHER_PUBLIC) }
        openExchange = { _, address -> FakeExchange(address) { response("404 Not Found", "Content-Length: 0", "") }.also { opened += it } }
        val failure = withContext(Dispatchers.Default) { assertFailsWith<ImageLoadException> { download(URL, 1000, 5.seconds) } }
        assertEquals("HTTP 404", failure.message)
        assertEquals(1, opened.size)
    }

    @Test fun itConnectsOnlyToTheCheckedAddressAndLooksUpOnce() = runTest {
        var lookups = 0
        resolveAddresses = { lookups++; listOf(PUBLIC) }
        var host: String? = null
        openExchange = { target, address ->
            host = target.host
            FakeExchange(address) { response("200 OK", "Content-Length: 5", "image") }.also { opened += it }
        }
        withContext(Dispatchers.Default) { download(URL, 1000, 5.seconds) }
        assertEquals(1, lookups)
        assertEquals("photos.example", host)
        assertContentEquals(PUBLIC, opened.single().address)
    }

    @Test fun aLinkThatIsntHttpsNeverConnects() = runTest {
        fake { fail("connected") }
        val failure = withContext(Dispatchers.Default) {
            assertFailsWith<ImageLoadException> { download("http://photos.example/a.png", 1000, 5.seconds) }
        }
        assertEquals("not a valid https link", failure.message)
        assertTrue(opened.isEmpty())
    }

    @Test fun loadsOfTheSameImageShareOneDownload() = runTest {
        val released = Flag()
        fake {
            while (!released.on) sleepBriefly()
            response("200 OK", "Content-Length: 5", "image")
        }
        // Each runs until it waits on the download, so both are waiting when it's released.
        val first = async(start = CoroutineStart.UNDISPATCHED) { RemoteImages.load(URL, 64) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { RemoteImages.load(URL, 64) }
        released.on = true
        // "image" isn't a real image, so both get null; what matters is the one download.
        assertNull(first.await())
        assertNull(second.await())
        assertEquals(1, opened.size)
    }

    @Test fun aLoadNobodyWaitsForAnyMoreStops() = runTest {
        fake { blockUntilAborted() }
        val load = launch(start = CoroutineStart.UNDISPATCHED) { RemoteImages.load(URL, 64) }
        waitUntil { opened.singleOrNull()?.started == true }
        load.cancelAndJoin()
        waitUntil { opened.single().closed }
        assertTrue(opened.single().aborted)
    }
}

internal class FakeExchange(val address: ByteArray, private val behavior: FakeExchange.(Int) -> ByteArray) : PinnedExchange {
    @Volatile var started = false
    @Volatile var aborted = false
    @Volatile var closed = false

    override fun run(request: ByteArray, maxBodyBytes: Int): ByteArray {
        started = true
        return behavior(maxBodyBytes)
    }

    override fun abort() {
        aborted = true
    }

    override fun close() {
        closed = true
    }

    /** Blocks like a socket read until [abort], then fails like a closed socket. */
    fun blockUntilAborted(): Nothing {
        while (!aborted) sleepBriefly()
        error("socket closed")
    }
}

/** A switch another thread can see at once. */
internal class Flag {
    @Volatile var on = false
}

/** Waits up to 2 s, checking often. */
internal fun waitUntil(condition: () -> Boolean) {
    repeat(400) {
        if (condition()) return
        sleepBriefly()
    }
    fail("waited too long")
}

/** Blocks this thread for about 5 ms. */
internal expect fun sleepBriefly()

private const val URL = "https://photos.example/a.png"
private val PUBLIC = ipv4(8, 8, 8, 8)
private val OTHER_PUBLIC = ipv4(8, 8, 4, 4)

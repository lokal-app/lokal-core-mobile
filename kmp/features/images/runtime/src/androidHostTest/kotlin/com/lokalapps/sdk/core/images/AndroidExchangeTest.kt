package com.lokalapps.sdk.core.images

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal actual fun sleepBriefly() = Thread.sleep(5)

class AndroidExchangeTest {
    /** A server that accepts and then says nothing, so the TLS handshake waits for ever. */
    @Test fun aSilentServerIsCutOffAtTheTimeout() = runBlocking {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            // Kept until the test ends: a connection nothing holds is closed when it's garbage collected, and the
            // exchange would then fail at once instead of waiting.
            val accepted = AtomicReference<Socket>()
            thread(isDaemon = true) { runCatching { accepted.set(server.accept()) } }
            try {
                val target = target(host = "localhost", port = server.localPort)
                val started = TimeSource.Monotonic.markNow()
                withContext(Dispatchers.Default) {
                    assertFailsWith<TimeoutCancellationException> {
                        withTimeout(200.milliseconds) { exchange(target, ipv4(127, 0, 0, 1), httpRequest(target), 1000) }
                    }
                }
                assertTrue(started.elapsedNow() < 2.seconds)
            } finally {
                accepted.get()?.close()
            }
        }
    }
}

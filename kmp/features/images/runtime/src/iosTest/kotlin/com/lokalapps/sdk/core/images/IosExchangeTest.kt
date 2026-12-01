@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.lokalapps.sdk.core.images

import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.posix.AF_INET
import platform.posix.INADDR_LOOPBACK
import platform.posix.SOCK_STREAM
import platform.posix.accept
import platform.posix.bind
import platform.posix.close
import platform.posix.getsockname
import platform.posix.listen
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.usleep

internal actual fun sleepBriefly() {
    usleep(5_000u)
}

class IosExchangeTest {
    /** A server that accepts and then says nothing, so the TLS handshake waits for ever. Ported from Payment. */
    @Test fun aSilentServerIsCutOffAtTheTimeout() = runBlocking {
        val (listener, port) = silentLoopbackServer()
        try {
            dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) {
                val accepted = accept(listener, null, null)
                if (accepted >= 0) {
                    usleep(2_000_000u)
                    close(accepted)
                }
            }
            val target = target(host = "localhost", port = port)
            val started = TimeSource.Monotonic.markNow()
            withContext(Dispatchers.Default) {
                assertFailsWith<TimeoutCancellationException> {
                    withTimeout(200.milliseconds) { exchange(target, ipv4(127, 0, 0, 1), httpRequest(target), 1000) }
                }
            }
            assertTrue(started.elapsedNow() < 1.seconds)
        } finally {
            close(listener)
        }
    }
}

private fun silentLoopbackServer(): Pair<Int, Int> = memScoped {
    val listener = socket(AF_INET, SOCK_STREAM, 0)
    check(listener >= 0)
    val address = alloc<sockaddr_in> {
        sin_len = sizeOf<sockaddr_in>().toUByte()
        sin_family = AF_INET.toUByte()
        sin_port = 0u
        sin_addr.s_addr = INADDR_LOOPBACK.toNetworkOrder()
    }
    check(bind(listener, address.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) == 0)
    check(listen(listener, 1) == 0)
    val addressSize = alloc<socklen_tVar>()
    addressSize.value = sizeOf<sockaddr_in>().convert()
    check(getsockname(listener, address.ptr.reinterpret(), addressSize.ptr) == 0)
    listener to address.sin_port.toNetworkOrder().toInt()
}

private fun UInt.toNetworkOrder(): UInt =
    ((this and 0x000000FFu) shl 24) or ((this and 0x0000FF00u) shl 8) or
        ((this and 0x00FF0000u) shr 8) or ((this and 0xFF000000u) shr 24)

private fun UShort.toNetworkOrder(): UShort = (((toUInt() and 0x00FFu) shl 8) or ((toUInt() and 0xFF00u) shr 8)).toUShort()

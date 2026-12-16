package com.lokalapps.sdk.core.buildtools.producer

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.*

class FrameworkDownloadTest {
    @Test fun `retries transient status then downloads successfully`() = withArchive { archive ->
        val requests = AtomicInteger()
        val payload = ByteArray(1000) { it.toByte() }
        val retries = mutableListOf<Pair<Int, Long>>()
        withHttpServer({ exchange ->
            if (requests.incrementAndGet() == 1) {
                exchange.responseHeaders.add("Retry-After", "0")
                exchange.sendResponseHeaders(503, -1)
            } else sendBytes(exchange, payload)
        }) { uri ->
            downloadFrameworkArchive(uri, archive, options()) { attempt, delay -> retries += attempt to delay }
        }
        assertEquals(2, requests.get())
        assertEquals(listOf(2 to 10L), retries)
        assertContentEquals(payload, Files.readAllBytes(archive))
    }

    @Test fun `limits transient retries and uses exponential backoff`() = withArchive { archive ->
        val requests = AtomicInteger()
        val delays = mutableListOf<Long>()
        withHttpServer({ exchange ->
            requests.incrementAndGet()
            exchange.sendResponseHeaders(502, -1)
        }) { uri ->
            val failure = assertFailsWith<IOException> {
                downloadFrameworkArchive(uri, archive, options()) { _, delay -> delays += delay }
            }
            assertTrue(failure.message.orEmpty().contains("3 attempts"))
        }
        assertEquals(3, requests.get())
        assertEquals(listOf(10L, 20L), delays)
    }

    @Test fun `does not retry permanent HTTP errors`() = withArchive { archive ->
        val requests = AtomicInteger()
        withHttpServer({ exchange ->
            requests.incrementAndGet()
            exchange.sendResponseHeaders(404, -1)
        }) { uri ->
            val failure = assertFailsWith<IOException> { downloadFrameworkArchive(uri, archive, options()) }
            assertTrue(failure.message.orEmpty().contains("HTTP 404"))
        }
        assertEquals(1, requests.get())
    }

    @Test fun `retries truncated responses and discards partial bytes`() = withArchive { archive ->
        val requests = AtomicInteger()
        val payload = "complete download".toByteArray()
        withHttpServer({ exchange ->
            if (requests.incrementAndGet() == 1) {
                exchange.sendResponseHeaders(200, 1000)
                exchange.responseBody.write("partial".toByteArray())
            } else sendBytes(exchange, payload)
        }) { uri -> downloadFrameworkArchive(uri, archive, options()) }
        assertEquals(2, requests.get())
        assertContentEquals(payload, Files.readAllBytes(archive))
    }

    @Test fun `idle timeout stops a stalled response body`() = withArchive { archive ->
        withHttpServer({ exchange ->
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.write(1)
            exchange.responseBody.flush()
            Thread.sleep(1000)
        }) { uri ->
            val started = System.nanoTime()
            val failure = assertFailsWith<IOException> {
                downloadFrameworkArchive(uri, archive, options(read = 150, attempts = 1))
            }
            assertTrue(failure.cause?.message.orEmpty().contains("waiting for data"))
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 2500)
        }
    }

    @Test fun `timeout also applies before response headers arrive`() = withArchive { archive ->
        withHttpServer({ exchange ->
            Thread.sleep(1500)
            sendBytes(exchange, byteArrayOf(1))
        }) { uri ->
            val started = System.nanoTime()
            val failure = assertFailsWith<IOException> {
                downloadFrameworkArchive(uri, archive, options(read = 200, attempts = 1))
            }
            assertTrue(failure.cause?.message.orEmpty().contains("waiting for data"))
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 2500)
        }
    }

    @Test fun `retry backoff consumes the shared deadline`() = withArchive { archive ->
        val requests = AtomicInteger()
        withHttpServer({ exchange ->
            requests.incrementAndGet()
            exchange.sendResponseHeaders(503, -1)
        }) { uri ->
            val started = System.nanoTime()
            val failure = assertFailsWith<IOException> {
                downloadFrameworkArchive(uri, archive, options(total = 3000).copy(retryDelayMillis = 1800))
            }
            assertTrue(failure.message.orEmpty().contains("another retry"))
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 4500)
        }
        assertEquals(2, requests.get())
    }

    @Test fun `total deadline stops a continuously active slow response without retrying`() = withArchive { archive ->
        val requests = AtomicInteger()
        withHttpServer({ exchange ->
            requests.incrementAndGet()
            exchange.sendResponseHeaders(200, 0)
            repeat(100) {
                exchange.responseBody.write(it)
                exchange.responseBody.flush()
                Thread.sleep(50)
            }
        }) { uri ->
            val started = System.nanoTime()
            val failure = assertFailsWith<IOException> {
                downloadFrameworkArchive(uri, archive, options(read = 500, total = 1200))
            }
            assertTrue(failure.message.orEmpty().contains("total deadline"))
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 3500)
        }
        assertEquals(1, requests.get())
    }

    @Test fun `retry after cannot extend the total budget`() = withArchive { archive ->
        val requests = AtomicInteger()
        withHttpServer({ exchange ->
            requests.incrementAndGet()
            exchange.responseHeaders.add("Retry-After", "60")
            exchange.sendResponseHeaders(429, -1)
        }) { uri ->
            val failure = assertFailsWith<IOException> {
                downloadFrameworkArchive(uri, archive, options(total = 3000))
            }
            assertTrue(failure.message.orEmpty().contains("another retry"))
        }
        assertEquals(1, requests.get())
    }

    @Test fun `follows ordinary redirects`() = withArchive { archive ->
        val payload = "redirected".toByteArray()
        withHttpServer({ exchange ->
            if (exchange.requestURI.path == "/vendor.zip") {
                exchange.responseHeaders.add("Location", "/payload")
                exchange.sendResponseHeaders(302, -1)
            } else sendBytes(exchange, payload)
        }) { uri -> downloadFrameworkArchive(uri, archive, options()) }
        assertContentEquals(payload, Files.readAllBytes(archive))
    }

    @Test fun `disk write errors are not retried`() = withArchive { archive ->
        val requests = AtomicInteger()
        Files.createDirectory(archive)
        withHttpServer({ exchange ->
            requests.incrementAndGet()
            sendBytes(exchange, byteArrayOf(1))
        }) { uri ->
            assertFailsWith<IOException> { downloadFrameworkArchive(uri, archive, options()) }
        }
        assertEquals(1, requests.get())
    }

    @Test fun `interruption cancels the download without retry and preserves interrupt status`() = withArchive { archive ->
        val requests = AtomicInteger()
        val sent = CountDownLatch(1)
        val failure = AtomicReference<Throwable>()
        val interrupted = AtomicBoolean()
        withHttpServer({ exchange ->
            requests.incrementAndGet()
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.write(1)
            exchange.responseBody.flush()
            sent.countDown()
            Thread.sleep(3000)
        }) { uri ->
            val worker = Thread {
                try { downloadFrameworkArchive(uri, archive, options()) }
                catch (caught: Throwable) { failure.set(caught); interrupted.set(Thread.currentThread().isInterrupted) }
            }
            worker.start()
            try {
                assertTrue(sent.await(3, TimeUnit.SECONDS))
                worker.interrupt()
                worker.join(2000)
                assertFalse(worker.isAlive)
                assertTrue(failure.get() is InterruptedIOException)
                assertTrue(interrupted.get())
            } finally {
                worker.interrupt()
                worker.join(2000)
            }
        }
        assertEquals(1, requests.get())
    }

    // Java 17's HTTP response stream swallows an interrupt while it waits for data, so this case needs its own test:
    // the interrupt comes only once the download is waiting for the body's second byte.
    @Test fun `an interrupt while the body is read stops the download`() = withArchive { archive ->
        val failure = AtomicReference<Throwable>()
        val interrupted = AtomicBoolean()
        withHttpServer({ exchange ->
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.write(1)
            exchange.responseBody.flush()
            Thread.sleep(3000)
        }) { uri ->
            val worker = Thread {
                try { downloadFrameworkArchive(uri, archive, options()) }
                catch (caught: Throwable) { failure.set(caught); interrupted.set(Thread.currentThread().isInterrupted) }
            }
            worker.start()
            try {
                // The first byte is on disk, so the next read has begun or is about to.
                val waitUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                while ((!Files.exists(archive) || Files.size(archive) < 1) && System.nanoTime() < waitUntil) Thread.sleep(10)
                assertEquals(1, Files.size(archive))
                Thread.sleep(200)
                worker.interrupt()
                worker.join(2000)
                assertFalse(worker.isAlive)
                assertTrue(failure.get() is InterruptedIOException, "was ${failure.get()}")
                assertTrue(interrupted.get())
            } finally {
                worker.interrupt()
                worker.join(2000)
            }
        }
    }

    private fun options(read: Int = 3000, total: Int = 5000, attempts: Int = 3) =
        FrameworkDownloadOptions(1000, read, total, attempts, 10)

    private fun withArchive(block: (Path) -> Unit) {
        val directory = Files.createTempDirectory("framework-download-test")
        try { block(directory.resolve("archive.zip")) }
        finally { deleteTree(directory) }
    }
}

internal fun withHttpServer(handler: (HttpExchange) -> Unit, block: (URI) -> Unit) {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val executor = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
    server.executor = executor
    server.createContext("/") { exchange ->
        try { handler(exchange) }
        catch (_: IOException) { /* A timed-out client may have disconnected. */ }
        catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        finally { exchange.close() }
    }
    server.start()
    try { block(URI("http://127.0.0.1:${server.address.port}/vendor.zip")) }
    finally { server.stop(0); executor.shutdownNow() }
}

internal fun sendBytes(exchange: HttpExchange, bytes: ByteArray) {
    exchange.sendResponseHeaders(200, bytes.size.toLong())
    exchange.responseBody.write(bytes)
}

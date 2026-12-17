package com.lokalapps.sdk.core.buildtools.producer

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread
import kotlin.test.*

class FrameworkDownloadTest {
    @Test fun `retries transient status then downloads successfully`() = withArchive { archive ->
        val requests = AtomicInteger()
        val payload = ByteArray(1000) { it.toByte() }
        val retries = mutableListOf<Triple<Int, Long, String>>()
        withHttpServer({ exchange ->
            if (requests.incrementAndGet() == 1) {
                exchange.responseHeaders.add("Retry-After", "0")
                exchange.sendResponseHeaders(503, -1)
            } else sendBytes(exchange, payload)
        }) { uri ->
            downloadFrameworkArchive(uri, archive, options()) { attempt, delay, reason ->
                retries += Triple(attempt, delay, reason)
            }
        }
        assertEquals(2, requests.get())
        assertEquals(listOf(Triple(2, 10L, "Framework server returned HTTP 503")), retries)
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
                downloadFrameworkArchive(uri, archive, options()) { _, delay, _ -> delays += delay }
            }
            assertEquals("Framework download failed after 3 attempts: Framework server returned HTTP 502", failure.message)
        }
        assertEquals(3, requests.get())
        assertEquals(listOf(10L, 20L), delays)
    }

    // Java gives this failure no message, and Gradle prints only the outermost one.
    @Test fun `says why each attempt failed`() = withArchive { archive ->
        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val reasons = mutableListOf<String>()
        val failure = assertFailsWith<IOException> {
            downloadFrameworkArchive(URI("http://127.0.0.1:$closedPort/vendor.zip"), archive, options()) { _, _, reason ->
                reasons += reason
            }
        }
        assertEquals(2, reasons.size)
        for (said in reasons + failure.message.orEmpty()) {
            assertContains(said, "Network failure while requesting framework, caused by ConnectException")
        }
    }

    @Test fun `doesn't repeat a redirect's URL, which may hold a token`() = withArchive { archive ->
        for (location in listOf("https://cdn.example/a b.zip?token=secret", "/a b.zip?token=secret", "ftp://cdn.example/b.zip?token=secret")) {
            withHttpServer({ exchange ->
                exchange.responseHeaders.add("Location", location)
                exchange.sendResponseHeaders(302, -1)
            }) { uri ->
                val failure = assertFailsWith<IOException> { downloadFrameworkArchive(uri, archive, options()) }
                assertFalse("secret" in failure.message.orEmpty(), failure.message)
            }
        }
    }

    // The response is written by hand: Java's server wouldn't send a header with a control character in it.
    @Test fun `doesn't repeat a header Java can't read, which may hold a token`() = withArchive { archive ->
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { server ->
            thread(isDaemon = true) {
                try {
                    while (true) server.accept().use { socket ->
                        socket.getInputStream().read(ByteArray(65536))
                        socket.getOutputStream().write(
                            "HTTP/1.1 302 Found\r\nLocation: /a\u0001.zip?token=secret\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    }
                } catch (_: SocketException) { /* The test closed the server. */ }
            }
            val reasons = mutableListOf<String>()
            val failure = assertFailsWith<IOException> {
                downloadFrameworkArchive(URI("http://127.0.0.1:${server.localPort}/vendor.zip"), archive, options()) { _, _, reason ->
                    reasons += reason
                }
            }
            for (said in reasons + failure.message.orEmpty()) assertFalse("secret" in said, said)
            assertContains(failure.message.orEmpty(), "ProtocolException")
        }
    }

    @Test fun `retries a connection dropped during the TLS handshake`() = withArchive { archive ->
        // How much of the client's hello the server reads before it closes the connection, and whether that's a reset,
        // which Java reports with a cause and a plain close without one.
        for ((read, reset) in listOf(0 to false, 65536 to false, 10 to true)) {
            val retries = mutableListOf<Int>()
            ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { server ->
                thread(isDaemon = true) {
                    try {
                        while (true) server.accept().use { socket ->
                            if (read > 0) socket.getInputStream().read(ByteArray(read))
                            if (reset) socket.setSoLinger(true, 0)
                        }
                    } catch (_: SocketException) { /* The test closed the server. */ }
                }
                val failure = assertFailsWith<IOException> {
                    downloadFrameworkArchive(URI("https://127.0.0.1:${server.localPort}/vendor.zip"), archive, options()) { attempt, _, _ ->
                        retries += attempt
                    }
                }
                assertContains(failure.message.orEmpty(), "failed after 3 attempts")
            }
            assertEquals(listOf(2, 3), retries, "read: $read, reset: $reset")
        }
    }

    @Test fun `does not retry a certificate it can't trust, and says so`() = withArchive { archive ->
        val keys = archive.resolveSibling("keys.p12")
        val keytool = ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
            "-genkeypair", "-alias", "test", "-keyalg", "RSA", "-dname", "CN=localhost", "-ext", "san=ip:127.0.0.1",
            "-keystore", keys.toString(), "-storetype", "PKCS12", "-storepass", "password")
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        assertEquals(0, keytool.waitFor())
        val store = KeyStore.getInstance("PKCS12").apply {
            Files.newInputStream(keys).use { load(it, "password".toCharArray()) }
        }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(store, "password".toCharArray()) }
        val context = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.httpsConfigurator = HttpsConfigurator(context)
        server.start()
        try {
            var retries = 0
            val failure = assertFailsWith<IOException> {
                downloadFrameworkArchive(URI("https://127.0.0.1:${server.address.port}/vendor.zip"), archive, options()) { _, _, _ -> retries++ }
            }
            assertEquals(0, retries)
            assertContains(failure.message.orEmpty(), "Could not request framework")
            assertContains(failure.message.orEmpty(), "unable to find valid certification path")
        } finally { server.stop(0) }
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

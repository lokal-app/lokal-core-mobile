package com.lokalapps.sdk.core.buildtools.producer

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLException

internal data class FrameworkDownloadOptions(
    val connectTimeoutMillis: Int,
    val readTimeoutMillis: Int,
    val downloadTimeoutMillis: Int,
    val maxAttempts: Int,
    val retryDelayMillis: Int,
) {
    init {
        require(connectTimeoutMillis > 0) { "connectTimeoutMillis must be positive" }
        require(readTimeoutMillis > 0) { "readTimeoutMillis must be positive" }
        require(downloadTimeoutMillis > 0) { "downloadTimeoutMillis must be positive" }
        require(maxAttempts in 1..10) { "maxDownloadAttempts must be between 1 and 10" }
        require(retryDelayMillis >= 0) { "retryDelayMillis must not be negative" }
    }
}

internal fun downloadFrameworkArchive(
    uri: URI,
    archive: Path,
    options: FrameworkDownloadOptions,
    onRetry: (attempt: Int, delayMillis: Long, reason: String) -> Unit = { _, _, _ -> },
) {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(options.downloadTimeoutMillis.toLong())
    if (uri.scheme.equals("file", ignoreCase = true)) {
        Files.newInputStream(Path.of(uri)).use { input ->
            Files.newOutputStream(archive).use { output ->
                val buffer = ByteArray(65536)
                while (true) {
                    remainingTime(deadline)
                    val length = input.read(buffer)
                    if (length < 0) break
                    output.write(buffer, 0, length)
                }
            }
        }
        remainingTime(deadline)
        return
    }
    require(uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) {
        "downloadUrl must use HTTPS, HTTP or file"
    }
    val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofMillis(options.connectTimeoutMillis.toLong()))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()
    val reader = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "framework-download-read").apply { isDaemon = true }
    }
    try {
        for (attempt in 1..options.maxAttempts) {
            try {
                downloadAttempt(client, uri, archive, options, deadline, reader)
                return
            } catch (failure: RetryableDownloadException) {
                if (attempt == options.maxAttempts) {
                    throw IOException("Framework download failed after $attempt attempts: ${describe(failure)}", failure)
                }
                val backoff = options.retryDelayMillis.toLong() * (1L shl (attempt - 1))
                val delay = maxOf(backoff, failure.retryAfterMillis)
                if (TimeUnit.MILLISECONDS.toNanos(delay) >= remainingTime(deadline)) {
                    throw DownloadDeadlineException(
                        "Download deadline does not allow another retry: ${describe(failure)}", failure)
                }
                onRetry(attempt + 1, delay, describe(failure))
                Thread.sleep(delay)
            }
        }
    } catch (interrupted: InterruptedException) {
        Thread.currentThread().interrupt()
        throw InterruptedIOException("Framework download interrupted").apply { initCause(interrupted) }
    } finally {
        reader.shutdownNow()
    }
}

private fun downloadAttempt(
    client: HttpClient,
    uri: URI,
    archive: Path,
    options: FrameworkDownloadOptions,
    deadline: Long,
    reader: ExecutorService,
) {
    val remaining = remainingTime(deadline)
    val request = HttpRequest.newBuilder(uri).timeout(Duration.ofNanos(remaining)).GET().build()
    val future = client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream())
    val headerTimeout = minOf(remaining, TimeUnit.MILLISECONDS.toNanos(options.readTimeoutMillis.toLong()))
    val response = try {
        future.get(headerTimeout, TimeUnit.NANOSECONDS)
    } catch (failure: TimeoutException) {
        future.cancel(true)
        throw timeoutFailure(headerTimeout == remaining)
    } catch (failure: ExecutionException) {
        val cause = failure.cause
        if (cause is HttpTimeoutException && System.nanoTime() >= deadline) {
            throw DownloadDeadlineException("Framework download exceeded its total deadline", cause)
        }
        if (cause is IOException && (cause !is SSLException || isDroppedConnection(cause))) {
            throw RetryableDownloadException("Network failure while requesting framework", cause)
        }
        throw IOException(describe(IOException("Could not request framework", cause)), cause)
    } catch (interrupted: InterruptedException) {
        future.cancel(true)
        throw interrupted
    }
    response.body().use { input ->
        val status = response.statusCode()
        if (status !in 200..299) {
            if (status in setOf(408, 429, 500, 502, 503, 504)) {
                throw RetryableDownloadException("Framework server returned HTTP $status",
                    retryAfterMillis = retryAfter(response.headers().firstValue("Retry-After").orElse(null)))
            }
            throw IOException("Framework server returned HTTP $status")
        }
        Files.newOutputStream(archive).use { output ->
            val buffer = ByteArray(65536)
            while (true) {
                val length = readWithTimeout(input, buffer, options.readTimeoutMillis, deadline, reader)
                if (length < 0) break
                // Disk failures are not network failures and must not be retried.
                output.write(buffer, 0, length)
            }
        }
    }
    remainingTime(deadline)
}

// Java reports a connection that ends during the TLS handshake as an SSLException, as it does a certificate it refuses.
// The first may work a moment later. It has the network's failure as its cause, or, when the server just closed the
// connection, only one of these messages.
private fun isDroppedConnection(failure: SSLException): Boolean =
    failure.message == "Remote host terminated the handshake" || failure.message == "Remote host closed the channel" ||
        generateSequence<Throwable>(failure) { it.cause }.any { it is SocketException || it is EOFException }

// The failure's message with its causes'. Gradle prints only the message of what a task throws, and not its causes.
// With each cause's type: a refused connection and an unknown host are both a ConnectException with no message.
// A cause's own message is given only where it's about the connection. Others may quote what the server sent, such as a
// redirect's URL, which can hold a token.
private fun describe(failure: IOException): String =
    failure.message + generateSequence(failure.cause) { it.cause }.joinToString("") { cause ->
        val aboutConnection = cause is SocketException || cause is SSLException || cause is HttpTimeoutException || cause is EOFException
        val message = cause.message?.takeIf { aboutConnection }
        ", caused by " + cause.javaClass.simpleName + message?.let { " ($it)" }.orEmpty()
    }

// The read runs on the reader's thread, and this thread waits for it. A read on this thread couldn't be relied on to
// stop for an interrupt: Java 17's HTTP response stream swallows one that comes while it waits for data.
private fun readWithTimeout(
    input: InputStream,
    buffer: ByteArray,
    idleTimeoutMillis: Int,
    deadline: Long,
    reader: ExecutorService,
): Int {
    if (Thread.currentThread().isInterrupted) throw InterruptedException()
    val remaining = remainingTime(deadline)
    val timeout = minOf(remaining, TimeUnit.MILLISECONDS.toNanos(idleTimeoutMillis.toLong()))
    val read = reader.submit<Int> { input.read(buffer) }
    try {
        return read.get(timeout, TimeUnit.NANOSECONDS)
    } catch (failure: TimeoutException) {
        stopRead(input)
        throw timeoutFailure(timeout == remaining)
    } catch (interrupted: InterruptedException) {
        stopRead(input)
        throw interrupted
    } catch (failure: ExecutionException) {
        val cause = failure.cause
        if (cause is IOException) throw RetryableDownloadException("Network failure while reading framework", cause)
        throw cause ?: failure
    }
}

// Closing the HTTP body cancels its subscription and unblocks a waiting read.
private fun stopRead(input: InputStream) {
    try { input.close() } catch (_: IOException) { }
}

private fun remainingTime(deadline: Long): Long {
    val remaining = deadline - System.nanoTime()
    if (remaining <= 0) throw DownloadDeadlineException("Framework download exceeded its total deadline")
    return remaining
}

private fun timeoutFailure(totalDeadline: Boolean): IOException =
    if (totalDeadline) DownloadDeadlineException("Framework download exceeded its total deadline")
    else RetryableDownloadException("Framework download timed out waiting for data")

private fun retryAfter(value: String?): Long {
    if (value == null) return 0
    val seconds = value.trim().toLongOrNull()
    if (seconds != null) return seconds.coerceIn(0, Int.MAX_VALUE.toLong()) * 1000
    return try {
        Duration.between(ZonedDateTime.now(), ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME))
            .coerceIn(Duration.ZERO, Duration.ofSeconds(Int.MAX_VALUE.toLong())).toMillis()
    } catch (_: java.time.DateTimeException) { 0 }
}

private class RetryableDownloadException(
    message: String,
    cause: Throwable? = null,
    val retryAfterMillis: Long = 0,
) : IOException(message, cause)

private class DownloadDeadlineException(message: String, cause: Throwable? = null) : IOException(message, cause)

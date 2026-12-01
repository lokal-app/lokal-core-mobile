package com.lokalapps.sdk.core.images

/** A plain HTTP/1.1 GET, ported from Payment. `Connection: close`, so the response ends when the socket does. */
internal fun httpRequest(target: RemoteTarget): ByteArray = buildString {
    append("GET ${target.requestTarget} HTTP/1.1\r\n")
    append("Host: ${target.hostHeader}\r\n")
    append("Accept-Encoding: identity\r\n")
    append("Connection: close\r\n\r\n")
}.encodeToByteArray()

/** Reads a whole response through [read], up to [maxBytes] of body plus the headers. Stops at once past that. */
internal fun readBoundedResponse(maxBytes: Int, read: (ByteArray) -> Int): ByteArray {
    val limit = maxBytes.toLong() + MAX_HTTP_HEADER_BYTES
    if (limit > Int.MAX_VALUE) throw ImageLoadException("limit too large, $maxBytes bytes")
    var output = ByteArray(minOf(HTTP_READ_BUFFER_SIZE, limit.toInt()))
    var total = 0
    val buffer = ByteArray(HTTP_READ_BUFFER_SIZE)
    while (true) {
        val count = read(buffer)
        if (count < 0) return output.copyOf(total)
        if (count == 0) throw ImageLoadException("connection read nothing")
        if (total.toLong() + count > limit) throw ImageLoadException("over $maxBytes bytes")
        if (total + count > output.size) {
            output = output.copyOf(minOf(limit.toInt(), maxOf(output.size * 2, total + count)))
        }
        buffer.copyInto(output, destinationOffset = total, endIndex = count)
        total += count
    }
}

/** The body of a direct 2xx [response], at most [maxBytes]. Redirects aren't followed: they fail like other statuses. */
internal fun httpBody(response: ByteArray, maxBytes: Int): ByteArray {
    val headerEnd = response.indexOfSequence(HEADER_SEPARATOR)
    if (headerEnd < 0 || headerEnd > MAX_HTTP_HEADER_BYTES) throw ImageLoadException("no HTTP headers")
    val lines = response.copyOfRange(0, headerEnd).decodeToString().split("\r\n")
    val status = lines.firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull()
        ?: throw ImageLoadException("no HTTP status")
    if (status !in 200..299) throw ImageLoadException("HTTP $status")

    val headers = lines.drop(1).mapNotNull { line ->
        val separator = line.indexOf(':')
        if (separator <= 0) null else line.substring(0, separator).trim().lowercase() to
            line.substring(separator + 1).trim()
    }.toMap()
    val body = response.copyOfRange(headerEnd + HEADER_SEPARATOR.size, response.size)
    if (headers["transfer-encoding"]?.split(',')?.any { it.trim().equals("chunked", true) } == true) {
        return decodeChunkedBody(body, maxBytes)
    }

    val contentLength = headers["content-length"]?.toLongOrNull()
    if (contentLength != null) {
        if (contentLength < 0) throw ImageLoadException("bad Content-Length $contentLength")
        if (contentLength > maxBytes) throw ImageLoadException("over $maxBytes bytes")
        if (contentLength > body.size) throw ImageLoadException("body ended at ${body.size} of $contentLength bytes")
        return body.copyOf(contentLength.toInt())
    }
    if (body.size > maxBytes) throw ImageLoadException("over $maxBytes bytes")
    return body
}

private fun decodeChunkedBody(body: ByteArray, maxBytes: Int): ByteArray {
    val chunks = mutableListOf<ByteArray>()
    var total = 0
    var offset = 0
    while (true) {
        val lineEnd = body.indexOfSequence(CRLF, offset)
        if (lineEnd < 0) throw ImageLoadException("bad chunked body")
        val size = body.copyOfRange(offset, lineEnd).decodeToString()
            .substringBefore(';')
            .trim()
            .toIntOrNull(16)
            ?: throw ImageLoadException("bad chunked body")
        offset = lineEnd + CRLF.size
        if (size == 0) break
        if (size < 0 || offset + size + CRLF.size > body.size) throw ImageLoadException("bad chunked body")
        if (total.toLong() + size > maxBytes) throw ImageLoadException("over $maxBytes bytes")
        chunks += body.copyOfRange(offset, offset + size)
        total += size
        offset += size
        if (!body.matchesAt(CRLF, offset)) throw ImageLoadException("bad chunked body")
        offset += CRLF.size
    }
    val result = ByteArray(total)
    var destination = 0
    chunks.forEach { chunk ->
        chunk.copyInto(result, destinationOffset = destination)
        destination += chunk.size
    }
    return result
}

private fun ByteArray.indexOfSequence(sequence: ByteArray, startIndex: Int = 0): Int {
    for (index in startIndex..size - sequence.size) {
        if (matchesAt(sequence, index)) return index
    }
    return -1
}

private fun ByteArray.matchesAt(sequence: ByteArray, index: Int): Boolean =
    index >= 0 && index + sequence.size <= size && sequence.indices.all { this[index + it] == sequence[it] }

internal const val MAX_HTTP_HEADER_BYTES = 65_536
private val HEADER_SEPARATOR = "\r\n\r\n".encodeToByteArray()
private val CRLF = "\r\n".encodeToByteArray()
private const val HTTP_READ_BUFFER_SIZE = 8_192

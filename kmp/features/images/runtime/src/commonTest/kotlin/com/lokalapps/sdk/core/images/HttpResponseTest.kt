package com.lokalapps.sdk.core.images

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HttpResponseTest {
    @Test fun aDirectSuccessGivesItsBody() {
        assertContentEquals(IMAGE, httpBody(response("200 OK", "Content-Length: 5", "image"), 5))
    }

    @Test fun aChunkedBodyIsJoined() {
        val chunked = response("200 OK", "Transfer-Encoding: chunked", "2\r\nim\r\n3\r\nage\r\n0\r\n\r\n")
        assertContentEquals(IMAGE, httpBody(chunked, 5))
    }

    @Test fun aRedirectFails() {
        val failure = assertFailsWith<ImageLoadException> {
            httpBody(response("302 Found", "Location: https://example.com/logo", ""), 10)
        }
        assertEquals("HTTP 302", failure.message)
    }

    @Test fun aBodyOverTheLimitFails() {
        assertFailsWith<ImageLoadException> { httpBody(response("200 OK", "Content-Length: 6", "images"), 5) }
        assertFailsWith<ImageLoadException> { httpBody(response("200 OK", "X: y", "images"), 5) }
        assertFailsWith<ImageLoadException> {
            httpBody(response("200 OK", "Transfer-Encoding: chunked", "6\r\nimages\r\n0\r\n\r\n"), 5)
        }
    }

    @Test fun aCutOffBodyFails() {
        assertFailsWith<ImageLoadException> { httpBody(response("200 OK", "Content-Length: 9", "image"), 10) }
    }

    @Test fun theRequestAsksForTheLinkDirectly() {
        val request = httpRequest(RemoteTarget("https://cdn.example/a.png?w=1", "cdn.example", 443, "/a.png?w=1", "cdn.example"))
        assertEquals(
            "GET /a.png?w=1 HTTP/1.1\r\nHost: cdn.example\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n",
            request.decodeToString(),
        )
    }

    @Test fun readingStopsPastTheLimit() {
        var read = 0
        assertFailsWith<ImageLoadException> {
            readBoundedResponse(1000) { buffer ->
                buffer.fill(1)
                read += buffer.size
                buffer.size
            }
        }
        // One buffer past the body and header limit, no more.
        assertEquals(true, read <= 1000 + MAX_HTTP_HEADER_BYTES + 8_192)
    }

    @Test fun readingEndsAtTheEndOfTheStream() {
        var sent = false
        val bytes = readBoundedResponse(10) { buffer ->
            if (sent) -1 else IMAGE.copyInto(buffer).let { sent = true; IMAGE.size }
        }
        assertContentEquals(IMAGE, bytes)
    }
}

internal fun response(status: String, header: String, body: String) =
    "HTTP/1.1 $status\r\n$header\r\n\r\n$body".encodeToByteArray()

private val IMAGE = "image".encodeToByteArray()

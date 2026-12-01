package com.lokalapps.sdk.core.images

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class RemoteUrlPolicyTest {
    private val realResolver = resolveAddresses

    @AfterTest fun restore() {
        resolveAddresses = realResolver
    }

    @Test fun onlyValidHttpsLinksParse() {
        listOf("http://8.8.8.8/logo.png", "not a URL", "https:///logo.png", "ftp://example.com/a.png")
            .forEach { assertNull(parseHttpsUrl(it), it) }
    }

    @Test fun aLinkParsesToItsRequestParts() {
        val target = assertNotNull(parseHttpsUrl("https://cdn.example.com:8443/a/b.png?w=1"))
        assertEquals("cdn.example.com", target.host)
        assertEquals(8443, target.port)
        assertEquals("/a/b.png?w=1", target.requestTarget)
        assertEquals("cdn.example.com:8443", target.hostHeader)

        val plain = assertNotNull(parseHttpsUrl("https://cdn.example.com"))
        assertEquals(HTTPS_PORT, plain.port)
        assertEquals("/", plain.requestTarget)
        assertEquals("cdn.example.com", plain.hostHeader)
    }

    @Test fun localAndPrivateAddressesAreBlocked() {
        listOf(
            ipv4(0, 0, 0, 0), ipv4(10, 0, 0, 1), ipv4(127, 0, 0, 1), ipv4(169, 254, 1, 1),
            ipv4(172, 16, 0, 1), ipv4(172, 31, 255, 255), ipv4(192, 168, 0, 1),
            ipv6("0000"), ipv6("0001"), ipv6("fc00", "0001"), ipv6("fe80", "0001"),
            ipv6("ffff", "7f00", "0001", mapped = true),
            byteArrayOf(1, 2, 3),
        ).forEach { assertTrue(isBlockedRemoteAddress(it), addressText(it) ?: "3 bytes") }
    }

    @Test fun publicAddressesAreAllowed() {
        listOf(ipv4(8, 8, 8, 8), ipv4(172, 32, 0, 1), ipv4(192, 169, 0, 1), GOOGLE_DNS_V6)
            .forEach { assertFalse(isBlockedRemoteAddress(it), addressText(it)) }
    }

    @Test fun addressesReadAsText() {
        assertEquals("8.8.8.8", addressText(ipv4(8, 8, 8, 8)))
        assertEquals("2001:4860:4860:0:0:0:0:8888", addressText(GOOGLE_DNS_V6))
    }

    @Test fun aHostWithAnyPrivateAddressIsRefused() = runTest {
        resolveAddresses = { listOf(ipv4(8, 8, 8, 8), ipv4(10, 0, 0, 1)) }
        val failure = assertFailsWith<ImageLoadException> { checkedAddresses(target()) }
        assertEquals("photos.example has a local or private address, 10.0.0.1", failure.message)
    }

    @Test fun aHostWithNoAddressOrAFailedLookupIsRefused() = runTest {
        resolveAddresses = { emptyList() }
        assertFailsWith<ImageLoadException> { checkedAddresses(target()) }
        resolveAddresses = { error("no such host") }
        val failure = assertFailsWith<ImageLoadException> { checkedAddresses(target()) }
        assertEquals("no address for photos.example: no such host", failure.message)
    }

    @Test fun aPublicHostKeepsAllItsAddresses() = runTest {
        resolveAddresses = { listOf(ipv4(8, 8, 8, 8), ipv4(8, 8, 4, 4)) }
        val addresses = checkedAddresses(target())
        assertContentEquals(ipv4(8, 8, 8, 8), addresses[0])
        assertContentEquals(ipv4(8, 8, 4, 4), addresses[1])
    }

    @Test fun localLinksAreRefusedWithTheRealLookup() = runTest {
        listOf("https://127.0.0.1/a.png", "https://10.0.0.1/a.png", "https://[::1]/a.png").forEach { url ->
            val target = assertNotNull(parseHttpsUrl(url), url)
            assertFailsWith<ImageLoadException>(url) { checkedAddresses(target) }
        }
    }
}

internal fun target(host: String = "photos.example", port: Int = HTTPS_PORT) =
    RemoteTarget("https://$host/a.png", host, port, "/a.png", host)

internal fun ipv4(a: Int, b: Int, c: Int, d: Int) = byteArrayOf(a.toByte(), b.toByte(), c.toByte(), d.toByte())

/** An IPv6 address from its first groups and its last one, or an IPv4-mapped one when [mapped]. */
private fun ipv6(vararg groups: String, mapped: Boolean = false): ByteArray {
    val words = IntArray(8)
    if (mapped) {
        words[5] = groups[0].toInt(16)
        words[6] = groups[1].toInt(16)
        words[7] = groups[2].toInt(16)
    } else {
        groups.dropLast(1).forEachIndexed { i, group -> words[i] = group.toInt(16) }
        words[7] = groups.last().toInt(16)
    }
    return ByteArray(16) { i -> (if (i % 2 == 0) words[i / 2] shr 8 else words[i / 2]).toByte() }
}

private val GOOGLE_DNS_V6 = ByteArray(16).also {
    listOf(0x20, 0x01, 0x48, 0x60, 0x48, 0x60).forEachIndexed { i, b -> it[i] = b.toByte() }
    it[14] = 0x88.toByte()
    it[15] = 0x88.toByte()
}

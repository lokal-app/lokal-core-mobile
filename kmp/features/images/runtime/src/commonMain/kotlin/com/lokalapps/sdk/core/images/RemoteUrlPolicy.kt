package com.lokalapps.sdk.core.images

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * Which remote links may be loaded, ported from Payment's `RemoteResourceUrlPolicy`. Only https, and only hosts whose
 * every address is public. The download then connects to those same addresses, so a second lookup can't send it to a
 * local one, and TLS still checks the link's host name.
 */
internal class RemoteTarget(
    val url: String,
    val host: String,
    val port: Int,
    /** Path and query, as sent in the request line. */
    val requestTarget: String,
    val hostHeader: String,
)

/** [rawUrl] as an https target, or null if it isn't a valid https link. */
internal expect fun parseHttpsUrl(rawUrl: String): RemoteTarget?

/** All of [host]'s addresses, 4 or 16 bytes each. Blocking. */
internal expect fun platformResolve(host: String): List<ByteArray>

/** Looks up a host's addresses. Tests swap it for a fake. */
internal var resolveAddresses: (String) -> List<ByteArray> = ::platformResolve

/** A lookup can't be stopped, so it runs here on its own: a load stops waiting for it when its time is up. */
private val lookups = CoroutineScope(SupervisorJob() + ioDispatcher)

/** [target]'s addresses, all of them public, or an [ImageLoadException] saying why not. */
internal suspend fun checkedAddresses(target: RemoteTarget): List<ByteArray> {
    val addresses = try {
        lookups.async { resolveAddresses(target.host) }.await()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw ImageLoadException("no address for ${target.host}: ${e.message}")
    }
    if (addresses.isEmpty()) throw ImageLoadException("no address for ${target.host}")
    addresses.firstOrNull(::isBlockedRemoteAddress)?.let {
        throw ImageLoadException("${target.host} has a local or private address, ${addressText(it)}")
    }
    return addresses
}

internal fun isBlockedRemoteAddress(address: ByteArray): Boolean = when (address.size) {
    IPV4_SIZE -> isBlockedIpv4(address)
    IPV6_SIZE -> isBlockedIpv6(address)
    else -> true
}

/** [address] as text: dotted for IPv4, hex groups for IPv6. Null for any other size. */
internal fun addressText(address: ByteArray): String? = when (address.size) {
    IPV4_SIZE -> address.joinToString(".") { (it.toInt() and 0xFF).toString() }
    IPV6_SIZE -> (address.indices step 2).joinToString(":") { address.word(it).toString(16) }
    else -> null
}

private fun isBlockedIpv4(address: ByteArray): Boolean {
    val first = address.octet(0)
    val second = address.octet(1)
    return first == 0 ||
        first == 10 ||
        first == 127 ||
        (first == 169 && second == 254) ||
        (first == 172 && second in 16..31) ||
        (first == 192 && second == 168)
}

private fun isBlockedIpv6(address: ByteArray): Boolean {
    if (address.all { it == 0.toByte() }) return true
    if (address.take(IPV6_SIZE - 1).all { it == 0.toByte() } && address.last() == 1.toByte()) return true

    val first = address.octet(0)
    val second = address.octet(1)
    if ((first and IPV6_UNIQUE_LOCAL_MASK) == IPV6_UNIQUE_LOCAL_PREFIX) return true
    if (first == IPV6_LOCAL_PREFIX && (second and IPV6_LOCAL_MASK) >= IPV6_LINK_LOCAL_PREFIX) return true

    val isIpv4Mapped = address.take(10).all { it == 0.toByte() } &&
        address.octet(10) == 0xFF && address.octet(11) == 0xFF
    val isIpv4Compatible = address.take(12).all { it == 0.toByte() }
    return (isIpv4Mapped || isIpv4Compatible) && isBlockedIpv4(address.copyOfRange(12, 16))
}

private fun ByteArray.octet(index: Int): Int = this[index].toInt() and 0xFF

private fun ByteArray.word(index: Int): Int = (octet(index) shl 8) or octet(index + 1)

internal const val IPV4_SIZE = 4
internal const val IPV6_SIZE = 16
internal const val HTTPS_PORT = 443
private const val IPV6_UNIQUE_LOCAL_MASK = 0xFE
private const val IPV6_UNIQUE_LOCAL_PREFIX = 0xFC
private const val IPV6_LOCAL_PREFIX = 0xFE
private const val IPV6_LOCAL_MASK = 0xC0
private const val IPV6_LINK_LOCAL_PREFIX = 0x80

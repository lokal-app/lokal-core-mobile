package com.lokalapps.sdk.core.images

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

internal actual fun parseHttpsUrl(rawUrl: String): RemoteTarget? {
    val url = runCatching { URL(rawUrl) }.getOrNull() ?: return null
    if (!url.protocol.equals("https", ignoreCase = true) || url.host.isBlank()) return null
    val port = url.port.takeIf { it >= 0 } ?: HTTPS_PORT
    return RemoteTarget(
        url = rawUrl,
        host = url.host,
        port = port,
        requestTarget = url.file.ifEmpty { "/" },
        hostHeader = if (port == HTTPS_PORT) url.host else "${url.host}:$port",
    )
}

internal actual fun platformResolve(host: String): List<ByteArray> =
    InetAddress.getAllByName(host).map(InetAddress::getAddress)

internal actual fun platformExchange(target: RemoteTarget, address: ByteArray): PinnedExchange =
    AndroidExchange(target, address)

/** A plain socket to the checked address, with TLS on top for the link's host. */
private class AndroidExchange(private val target: RemoteTarget, private val address: ByteArray) : PinnedExchange {
    private val socket = Socket()
    @Volatile private var tls: SSLSocket? = null

    override fun run(request: ByteArray, maxBodyBytes: Int): ByteArray {
        // No timeouts here: the load's own timeout aborts, which closes the socket.
        socket.connect(InetSocketAddress(InetAddress.getByAddress(address), target.port))
        val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
            .createSocket(socket, target.host, target.port, true) as SSLSocket
        this.tls = tls
        tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        tls.startHandshake()
        tls.outputStream.write(request)
        tls.outputStream.flush()
        return readBoundedResponse(maxBodyBytes) { tls.inputStream.read(it) }
    }

    /** Closing the plain socket ends a blocked connect, handshake or read. */
    override fun abort() = socket.close()

    override fun close() {
        tls?.close()
        socket.close()
    }
}

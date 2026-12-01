@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.lokalapps.sdk.core.images

import kotlin.concurrent.Volatile
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import platform.CFNetwork.kCFStreamPropertySSLSettings
import platform.CFNetwork.kCFStreamSSLPeerName
import platform.CFNetwork.kCFStreamSSLValidatesCertificateChain
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFReadStreamClose
import platform.CoreFoundation.CFReadStreamOpen
import platform.CoreFoundation.CFReadStreamRead
import platform.CoreFoundation.CFReadStreamRefVar
import platform.CoreFoundation.CFReadStreamSetProperty
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStreamCreatePairWithSocket
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFWriteStreamClose
import platform.CoreFoundation.CFWriteStreamOpen
import platform.CoreFoundation.CFWriteStreamRef
import platform.CoreFoundation.CFWriteStreamRefVar
import platform.CoreFoundation.CFWriteStreamSetProperty
import platform.CoreFoundation.CFWriteStreamWrite
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFStreamPropertySocketSecurityLevel
import platform.CoreFoundation.kCFStreamSocketSecurityLevelNegotiatedSSL
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.Foundation.NSURLComponents
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.AF_UNSPEC
import platform.posix.AI_NUMERICHOST
import platform.posix.AI_NUMERICSERV
import platform.posix.EINPROGRESS
import platform.posix.EINTR
import platform.posix.F_GETFL
import platform.posix.F_SETFL
import platform.posix.IPPROTO_TCP
import platform.posix.O_NONBLOCK
import platform.posix.POLLOUT
import platform.posix.SHUT_RDWR
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_ERROR
import platform.posix.addrinfo
import platform.posix.close
import platform.posix.connect
import platform.posix.fcntl
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.getsockopt
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.posix_errno
import platform.posix.shutdown
import platform.posix.sockaddr
import platform.posix.socket
import platform.posix.socklen_tVar

internal actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

internal actual fun parseHttpsUrl(rawUrl: String): RemoteTarget? {
    val components = runCatching { NSURLComponents.componentsWithString(rawUrl) }.getOrNull() ?: return null
    if (!components.scheme.equals("https", ignoreCase = true)) return null
    val host = components.host?.takeIf { it.isNotBlank() } ?: return null
    val port = components.port?.intValue ?: HTTPS_PORT
    if (port !in 1..MAX_PORT) return null

    val path = components.percentEncodedPath.orEmpty().ifEmpty { "/" }
    val headerHost = if (host.contains(':')) "[$host]" else host
    return RemoteTarget(
        url = rawUrl,
        host = host,
        port = port,
        requestTarget = components.percentEncodedQuery?.let { "$path?$it" } ?: path,
        hostHeader = if (port == HTTPS_PORT) headerHost else "$headerHost:$port",
    )
}

internal actual fun platformResolve(host: String): List<ByteArray> = memScoped {
    val result = alloc<CPointerVar<addrinfo>>()
    result.value = null
    val status = getaddrinfo(host, null, null, result.ptr)
    if (status != 0) error("getaddrinfo failed, $status")
    val first = result.value ?: return@memScoped emptyList()
    try {
        buildList {
            var current: CPointer<addrinfo>? = first
            while (current != null) {
                val info = current.pointed
                val socketAddress = info.ai_addr
                val bytes = socketAddress?.reinterpret<UByteVar>()
                // Darwin's sockaddr_in and sockaddr_in6 keep the address at these fixed offsets.
                val address = when (socketAddress?.pointed?.sa_family?.toInt()) {
                    AF_INET -> (bytes?.plus(IPV4_ADDRESS_OFFSET))?.readBytes(IPV4_SIZE)
                    AF_INET6 -> (bytes?.plus(IPV6_ADDRESS_OFFSET))?.readBytes(IPV6_SIZE)
                    else -> null
                }
                if (address != null && none { it.contentEquals(address) }) add(address)
                current = info.ai_next
            }
        }
    } finally {
        freeaddrinfo(first)
    }
}

internal actual fun platformExchange(target: RemoteTarget, address: ByteArray): PinnedExchange = IosExchange(target, address)

/** A POSIX socket to the checked address, with TLS on top through CFStream for the link's host. */
private class IosExchange(private val target: RemoteTarget, private val address: ByteArray) : PinnedExchange {
    @Volatile private var socketFd = -1
    @Volatile private var aborted = false

    override fun run(request: ByteArray, maxBodyBytes: Int): ByteArray {
        val numericAddress = addressText(address) ?: error("bad address")
        connectSocket(numericAddress)
        return exchangeTls(socketFd, target.host, request, maxBodyBytes)
    }

    /** Shutting the socket down ends a blocked read. The socket itself stays open until [close]. */
    override fun abort() {
        aborted = true
        socketFd.takeIf { it >= 0 }?.let { shutdown(it, SHUT_RDWR) }
    }

    override fun close() {
        socketFd.takeIf { it >= 0 }?.let { close(it) }
        socketFd = -1
    }

    private fun connectSocket(numericAddress: String) = memScoped {
        val hints = alloc<addrinfo> {
            ai_flags = AI_NUMERICHOST or AI_NUMERICSERV
            ai_family = AF_UNSPEC
            ai_socktype = SOCK_STREAM
            ai_protocol = IPPROTO_TCP
        }
        val result = alloc<CPointerVar<addrinfo>>()
        result.value = null
        if (getaddrinfo(numericAddress, target.port.toString(), hints.ptr, result.ptr) != 0) error("bad address $numericAddress")
        val info = result.value ?: error("bad address $numericAddress")
        try {
            val fd = socket(info.pointed.ai_family, info.pointed.ai_socktype, info.pointed.ai_protocol)
            if (fd < 0) error("no socket, errno ${posix_errno()}")
            socketFd = fd
            connectUntilAborted(fd, info.pointed.ai_addr, info.pointed.ai_addrlen)
        } finally {
            freeaddrinfo(info)
        }
    }

    /** Connects without blocking, checking for [abort] every [POLL_SLICE_MS]. */
    private fun connectUntilAborted(fd: Int, address: CPointer<sockaddr>?, addressLength: UInt) = memScoped {
        val flags = fcntl(fd, F_GETFL, 0)
        if (flags < 0 || fcntl(fd, F_SETFL, flags or O_NONBLOCK) < 0) error("fcntl failed, errno ${posix_errno()}")
        try {
            if (aborted) error("aborted")
            if (connect(fd, address, addressLength) == 0) return@memScoped
            if (posix_errno() != EINPROGRESS) error("connect failed, errno ${posix_errno()}")
            val descriptor = alloc<pollfd> {
                this.fd = fd
                events = POLLOUT.toShort()
            }
            while (true) {
                if (aborted) error("aborted")
                descriptor.revents = 0
                val ready = poll(descriptor.ptr, 1u, POLL_SLICE_MS)
                if (ready > 0) break
                if (ready < 0 && posix_errno() != EINTR) error("poll failed, errno ${posix_errno()}")
            }
            val socketError = alloc<IntVar>()
            val errorSize = alloc<socklen_tVar>()
            errorSize.value = sizeOf<IntVar>().convert()
            if (getsockopt(fd, SOL_SOCKET, SO_ERROR, socketError.ptr, errorSize.ptr) != 0 || socketError.value != 0) {
                error("connect failed, error ${socketError.value}")
            }
        } finally {
            fcntl(fd, F_SETFL, flags)
        }
    }
}

/** TLS over the connected [socketFd], checking the certificate for [host]. Leaves the socket open. */
private fun exchangeTls(socketFd: Int, host: String, request: ByteArray, maxBodyBytes: Int): ByteArray = memScoped {
    val peerName = CFStringCreateWithCString(null, host, kCFStringEncodingUTF8) ?: error("no peer name")
    val sslSettings = CFDictionaryCreateMutable(null, 0, null, null) ?: run {
        CFRelease(peerName)
        error("no TLS settings")
    }
    val readStreamVar = alloc<CFReadStreamRefVar>()
    val writeStreamVar = alloc<CFWriteStreamRefVar>()
    readStreamVar.value = null
    writeStreamVar.value = null
    try {
        CFDictionarySetValue(sslSettings, kCFStreamSSLPeerName, peerName)
        CFDictionarySetValue(sslSettings, kCFStreamSSLValidatesCertificateChain, kCFBooleanTrue)
        CFStreamCreatePairWithSocket(null, socketFd, readStreamVar.ptr, writeStreamVar.ptr)
        val readStream = readStreamVar.value ?: error("no read stream")
        val writeStream = writeStreamVar.value ?: error("no write stream")
        val secured = CFReadStreamSetProperty(readStream, kCFStreamPropertySocketSecurityLevel, kCFStreamSocketSecurityLevelNegotiatedSSL) &&
            CFWriteStreamSetProperty(writeStream, kCFStreamPropertySocketSecurityLevel, kCFStreamSocketSecurityLevelNegotiatedSSL) &&
            CFReadStreamSetProperty(readStream, kCFStreamPropertySSLSettings, sslSettings) &&
            CFWriteStreamSetProperty(writeStream, kCFStreamPropertySSLSettings, sslSettings)
        if (!secured) error("TLS not set up")
        if (!CFReadStreamOpen(readStream) || !CFWriteStreamOpen(writeStream)) error("streams didn't open")
        writeAll(writeStream, request)
        readBoundedResponse(maxBodyBytes) { buffer ->
            buffer.usePinned {
                when (val count = CFReadStreamRead(readStream, it.addressOf(0).reinterpret(), buffer.size.toLong())) {
                    0L -> -1
                    -1L -> error("TLS read failed")
                    else -> count.toInt()
                }
            }
        }
    } finally {
        readStreamVar.value?.let {
            CFReadStreamClose(it)
            CFRelease(it)
        }
        writeStreamVar.value?.let {
            CFWriteStreamClose(it)
            CFRelease(it)
        }
        CFRelease(sslSettings)
        CFRelease(peerName)
    }
}

private fun writeAll(writeStream: CFWriteStreamRef, bytes: ByteArray) {
    var offset = 0
    while (offset < bytes.size) {
        val written = bytes.usePinned {
            CFWriteStreamWrite(writeStream, it.addressOf(offset).reinterpret(), (bytes.size - offset).toLong())
        }
        if (written <= 0) error("TLS write failed")
        offset += written.toInt()
    }
}

private const val IPV4_ADDRESS_OFFSET = 4
private const val IPV6_ADDRESS_OFFSET = 8
private const val MAX_PORT = 65_535
private const val POLL_SLICE_MS = 100

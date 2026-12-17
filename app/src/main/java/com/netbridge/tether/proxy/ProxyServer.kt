package com.netbridge.tether.proxy

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Dual-protocol (HTTP/HTTPS CONNECT + SOCKS5) proxy server on a single TCP port.
 * Detects the protocol from the first byte of each incoming connection:
 * 0x05 -> SOCKS5, otherwise -> HTTP/CONNECT.
 */
class ProxyServer(private val port: Int) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    val bytesReceived = AtomicLong(0L)
    val bytesSent = AtomicLong(0L)
    val activeConnections = AtomicInteger(0)

    fun start() {
        if (acceptJob?.isActive == true) return
        val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress("0.0.0.0", port))
        }
        serverSocket = server

        acceptJob = scope.launch {
            while (isActive && !server.isClosed) {
                try {
                    val client = server.accept()
                    launch { handleClient(client) }
                } catch (_: IOException) {
                    if (server.isClosed) break
                }
            }
        }
    }

    fun stop() {
        try {
            serverSocket?.close()
        } catch (_: IOException) {
        }
        serverSocket = null
        acceptJob?.cancel()
        scope.cancel()
    }

    private suspend fun handleClient(client: Socket) {
        activeConnections.incrementAndGet()
        try {
            client.tcpNoDelay = true
            client.soTimeout = 60_000
            val input = BufferedInputStream(client.getInputStream(), 16 * 1024)
            val output = client.getOutputStream()

            input.mark(1)
            val firstByte = input.read()
            if (firstByte == -1) return
            input.reset()

            if (firstByte == 0x05) {
                handleSocks5(input, output)
            } else {
                handleHttp(input, output)
            }
        } catch (_: Exception) {
            // Connection closed or timed out normally
        } finally {
            activeConnections.decrementAndGet()
            try {
                client.close()
            } catch (_: IOException) {
            }
        }
    }

    private suspend fun handleSocks5(input: BufferedInputStream, output: OutputStream) {
        val version = input.read()
        val nMethods = input.read()
        if (version != 0x05 || nMethods <= 0) return

        val methods = ByteArray(nMethods)
        readFully(input, methods)
        // Reply: version 5, NO AUTHENTICATION REQUIRED (0x00)
        output.write(byteArrayOf(0x05, 0x00))
        output.flush()

        val ver = input.read()
        val cmd = input.read()
        input.read() // reserved
        val atyp = input.read()

        if (ver != 0x05 || cmd != 0x01) {
            output.write(byteArrayOf(0x05, 0x07, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            output.flush()
            return
        }

        val targetHost: String = when (atyp) {
            0x01 -> { // IPv4
                val addr = ByteArray(4)
                readFully(input, addr)
                InetAddress.getByAddress(addr).hostAddress ?: return
            }
            0x03 -> { // Domain name
                val len = input.read()
                if (len <= 0) return
                val domain = ByteArray(len)
                readFully(input, domain)
                String(domain, Charsets.US_ASCII)
            }
            0x04 -> { // IPv6
                val addr = ByteArray(16)
                readFully(input, addr)
                InetAddress.getByAddress(addr).hostAddress ?: return
            }
            else -> return
        }

        val portHi = input.read()
        val portLo = input.read()
        if (portHi == -1 || portLo == -1) return
        val targetPort = (portHi shl 8) or portLo

        val remote = try {
            Socket().apply {
                tcpNoDelay = true
                connect(InetSocketAddress(targetHost, targetPort), 15_000)
                soTimeout = 60_000
            }
        } catch (_: Exception) {
            output.write(byteArrayOf(0x05, 0x05, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            output.flush()
            return
        }

        remote.use { target ->
            output.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            output.flush()
            relayBidirectional(input, output, target.getInputStream(), target.getOutputStream())
        }
    }

    private suspend fun handleHttp(input: BufferedInputStream, output: OutputStream) {
        val headerBytes = readHttpHeader(input) ?: return
        val headerText = String(headerBytes, Charsets.ISO_8859_1)
        val lines = headerText.split("\r\n")
        if (lines.isEmpty()) return

        val requestLine = lines[0]
        val parts = requestLine.split(" ")
        if (parts.size < 3) return

        val method = parts[0].uppercase()
        val target = parts[1]
        val httpVersion = parts[2]

        if (method == "CONNECT") {
            val hostPort = target.split(":")
            val host = hostPort[0]
            val targetPort = hostPort.getOrNull(1)?.toIntOrNull() ?: 443

            val remote = try {
                Socket().apply {
                    tcpNoDelay = true
                    connect(InetSocketAddress(host, targetPort), 15_000)
                    soTimeout = 60_000
                }
            } catch (_: Exception) {
                output.write("$httpVersion 502 Bad Gateway\r\n\r\n".toByteArray(Charsets.US_ASCII))
                output.flush()
                return
            }

            remote.use { sock ->
                output.write("$httpVersion 200 Connection Established\r\n\r\n".toByteArray(Charsets.US_ASCII))
                output.flush()
                relayBidirectional(input, output, sock.getInputStream(), sock.getOutputStream())
            }
        } else {
            val uri = try {
                URI(target)
            } catch (_: Exception) {
                null
            }
            val hostHeader = lines.drop(1)
                .firstOrNull { it.startsWith("Host:", ignoreCase = true) }
                ?.substringAfter(":")?.trim()

            val host = uri?.host ?: hostHeader?.substringBefore(":") ?: return
            val targetPort = when {
                uri != null && uri.port > 0 -> uri.port
                hostHeader?.contains(":") == true -> hostHeader.substringAfter(":").toIntOrNull() ?: 80
                else -> 80
            }

            val path = if (uri != null && uri.scheme != null) {
                val rawPath = uri.rawPath?.ifEmpty { "/" } ?: "/"
                val rawQuery = uri.rawQuery?.let { "?$it" } ?: ""
                "$rawPath$rawQuery"
            } else {
                target
            }

            val rewrittenHeaders = buildString {
                append("$method $path $httpVersion\r\n")
                for (i in 1 until lines.size) {
                    val line = lines[i]
                    if (line.isEmpty()) break
                    if (!line.startsWith("Proxy-Connection:", ignoreCase = true)) {
                        append(line).append("\r\n")
                    }
                }
                append("\r\n")
            }

            val remote = try {
                Socket().apply {
                    tcpNoDelay = true
                    connect(InetSocketAddress(host, targetPort), 15_000)
                    soTimeout = 60_000
                }
            } catch (_: Exception) {
                output.write("$httpVersion 502 Bad Gateway\r\n\r\n".toByteArray(Charsets.US_ASCII))
                output.flush()
                return
            }

            remote.use { sock ->
                val remoteOut = sock.getOutputStream()
                val headerPayload = rewrittenHeaders.toByteArray(Charsets.ISO_8859_1)
                remoteOut.write(headerPayload)
                remoteOut.flush()
                bytesSent.addAndGet(headerPayload.size.toLong())
                relayBidirectional(input, output, sock.getInputStream(), remoteOut)
            }
        }
    }

    private suspend fun relayBidirectional(
        clientIn: InputStream,
        clientOut: OutputStream,
        remoteIn: InputStream,
        remoteOut: OutputStream
    ) = coroutineScope {
        val upload = launch(Dispatchers.IO) {
            copyStream(clientIn, remoteOut, bytesSent)
        }
        val download = launch(Dispatchers.IO) {
            copyStream(remoteIn, clientOut, bytesReceived)
        }
        upload.join()
        download.join()
    }

    private fun copyStream(input: InputStream, output: OutputStream, counter: AtomicLong) {
        val buffer = ByteArray(16 * 1024)
        try {
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                output.write(buffer, 0, read)
                output.flush()
                counter.addAndGet(read.toLong())
            }
        } catch (_: IOException) {
            // Stream closed
        }
    }

    private fun readHttpHeader(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream(1024)
        var state = 0
        while (out.size() < 32 * 1024) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (state == 4) return out.toByteArray()
        }
        return null
    }

    private fun readFully(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read == -1) throw IOException("Unexpected EOF")
            offset += read
        }
    }
}

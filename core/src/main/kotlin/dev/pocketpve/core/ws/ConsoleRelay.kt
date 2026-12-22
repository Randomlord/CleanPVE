package dev.pocketpve.core.ws

import dev.pocketpve.core.model.sanitize
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit

/**
 * Local WebSocket bridge for noVNC and xterm.js.
 *
 * The page is served from 127.0.0.1 so the WebView never has to trust the Proxmox
 * certificate itself. Bytes are relayed through OkHttp, which enforces the pinned cert
 * and can set the Authorization or cookie header a browser WebSocket cannot.
 */
class ConsoleRelay(
    private val upstreamRequest: Request,
    private val client: OkHttpClient,
    private val files: Map<String, Asset>,
) : AutoCloseable {
    data class Asset(val contentType: String, val bytes: ByteArray)

    data class Failure(val httpCode: Int?, val message: String, val authRejected: Boolean)

    @Volatile var failure: Failure? = null
        private set

    @Volatile var onFailure: ((Failure) -> Unit)? = null

    private val server = ServerSocket()
    private val sockets = mutableSetOf<Socket>()
    private val wsClient = client.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(0, TimeUnit.MILLISECONDS)
        .build()

    val port: Int get() = server.localPort

    fun start() {
        server.reuseAddress = true
        server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        Thread(::loop).apply {
            isDaemon = true
            name = "pocket-console"
            start()
        }
    }

    private fun loop() {
        while (!server.isClosed) {
            val socket = try {
                server.accept()
            } catch (_: Exception) {
                break
            }
            socket.tcpNoDelay = true
            synchronized(sockets) { sockets += socket }
            Thread {
                try {
                    handle(socket)
                } catch (_: Exception) {
                    closeSocket(socket)
                }
            }.apply {
                isDaemon = true
                name = "pocket-console-conn"
                start()
            }
        }
    }

    private fun handle(socket: Socket) {
        val headerText = readHeaders(socket) ?: run {
            closeSocket(socket)
            return
        }
        val parsed = parseRequest(headerText) ?: run {
            writeHttp(socket, 400, "Bad request")
            closeSocket(socket)
            return
        }
        val (requestLine, headers) = parsed
        val parts = requestLine.split(" ")
        val method = parts.getOrNull(0) ?: ""
        val target = parts.getOrNull(1) ?: "/"
        val path = target.substringBefore('?')
        if (!hostAllowed(headers["host"])) {
            writeHttp(socket, 403, "Forbidden")
            closeSocket(socket)
            return
        }
        val origin = headers["origin"]
        if (origin != null && !originAllowed(origin)) {
            writeHttp(socket, 403, "Forbidden")
            closeSocket(socket)
            return
        }
        if (method != "GET") {
            writeHttp(socket, 405, "Method not allowed")
            closeSocket(socket)
            return
        }
        val upgrade = headers["upgrade"]?.lowercase()
        if (path == "/ws" && upgrade == "websocket") {
            val key = headers["sec-websocket-key"]
            if (key.isNullOrBlank()) {
                writeHttp(socket, 400, "Missing websocket key")
                closeSocket(socket)
                return
            }
            val protocol = headers["sec-websocket-protocol"]?.split(",")?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            startWebSocket(socket, key, protocol)
            return
        }
        if (path.contains("..")) {
            writeHttp(socket, 400, "Bad request")
            closeSocket(socket)
            return
        }
        val asset = files[path]
        if (asset == null) {
            writeHttp(socket, 404, "Not found")
            closeSocket(socket)
            return
        }
        val head = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: ").append(asset.contentType).append("\r\n")
            append("Content-Length: ").append(asset.bytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        writeRaw(socket, head.toByteArray(Charsets.US_ASCII))
        writeRaw(socket, asset.bytes)
        closeSocket(socket)
    }

    private fun startWebSocket(socket: Socket, key: String, protocol: String?) {
        val accept = WsCodec.accept(key)
        val response = buildString {
            append("HTTP/1.1 101 Switching Protocols\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Accept: ").append(accept).append("\r\n")
            if (protocol != null) append("Sec-WebSocket-Protocol: ").append(protocol).append("\r\n")
            append("\r\n")
        }
        writeRaw(socket, response.toByteArray(Charsets.US_ASCII))
        val gate = Any()
        val queue = ArrayDeque<Pair<Int, ByteArray>>()
        var opened = false
        var upstream: WebSocket? = null
        val socketLock = Any()

        fun sendUpstream(opcode: Int, bytes: ByteArray) {
            val socketToUse = synchronized(gate) {
                if (!opened) {
                    queue.addLast(opcode to bytes)
                    return
                }
                upstream
            } ?: return
            if (opcode == WsCodec.OP_TEXT) {
                socketToUse.send(bytes.toString(Charsets.UTF_8))
            } else {
                socketToUse.send(bytes.toByteString())
            }
        }

        fun writeFrame(frame: WsFrame) {
            synchronized(socketLock) {
                writeRaw(socket, WsCodec.encode(frame))
            }
        }

        val webSocket = wsClient.newWebSocket(upstreamRequest, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val pending = synchronized(gate) {
                    opened = true
                    upstream = webSocket
                    val copy = queue.toList()
                    queue.clear()
                    copy
                }
                pending.forEach { (opcode, bytes) ->
                    if (opcode == WsCodec.OP_TEXT) webSocket.send(bytes.toString(Charsets.UTF_8))
                    else webSocket.send(bytes.toByteString())
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                writeFrame(WsFrame(WsCodec.OP_TEXT, text.toByteArray(Charsets.UTF_8)))
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                writeFrame(WsFrame(WsCodec.OP_BINARY, bytes.toByteArray()))
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
                closeSocket(socket)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                reportFailure(response?.code, t.message ?: "Console connection failed")
                webSocket.cancel()
                closeSocket(socket)
            }
        })

        val decoder = WsCodec.Decoder()
        var fragmentOpcode = -1
        val fragment = ByteArrayOutputStream()
        val input = socket.getInputStream()
        val buffer = ByteArray(16 * 1024)
        try {
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                val frames = decoder.append(buffer, 0, count)
                for (frame in frames) {
                    when (frame.opcode) {
                        WsCodec.OP_CLOSE -> {
                            webSocket.close(1000, "bye")
                            closeSocket(socket)
                            return
                        }
                        WsCodec.OP_PING -> writeFrame(WsFrame(WsCodec.OP_PONG, frame.payload))
                        WsCodec.OP_PONG -> Unit
                        WsCodec.OP_CONTINUATION -> {
                            if (fragmentOpcode < 0) continue
                            fragment.write(frame.payload)
                            if (frame.fin) {
                                val bytes = fragment.toByteArray()
                                val opcode = fragmentOpcode
                                fragment.reset()
                                fragmentOpcode = -1
                                sendUpstream(opcode, bytes)
                            }
                        }
                        else -> {
                            fragment.reset()
                            fragmentOpcode = frame.opcode
                            fragment.write(frame.payload)
                            if (frame.fin) {
                                val bytes = fragment.toByteArray()
                                fragment.reset()
                                fragmentOpcode = -1
                                sendUpstream(frame.opcode, bytes)
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            webSocket.cancel()
        } finally {
            closeSocket(socket)
        }
    }

    private fun reportFailure(code: Int?, message: String) {
        if (failure != null) return
        val value = Failure(code, sanitize(message), code == 401 || code == 403)
        failure = value
        onFailure?.invoke(value)
    }

    private fun hostAllowed(header: String?): Boolean {
        if (header.isNullOrBlank()) return false
        val host = if (header.trim().startsWith("[")) {
            header.substringBefore(']').trim() + "]"
        } else {
            header.substringBefore(':').trim()
        }.lowercase()
        return host == "localhost" || host == "127.0.0.1" || host == "[::1]" || host == "::1"
    }

    private fun originAllowed(origin: String): Boolean {
        val port = server.localPort
        return origin == "http://localhost:$port" ||
            origin == "http://127.0.0.1:$port" ||
            origin == "https://localhost:$port" ||
            origin == "https://127.0.0.1:$port"
    }

    private fun readHeaders(socket: Socket): String? {
        val input = socket.getInputStream()
        val out = ByteArrayOutputStream()
        var matched = 0
        val marker = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (out.size() < 16 * 1024) {
            val value = input.read()
            if (value < 0) return null
            out.write(value)
            matched = if (value.toByte() == marker[matched]) matched + 1 else if (value.toByte() == marker[0]) 1 else 0
            if (matched == marker.size) break
        }
        if (matched != marker.size) return null
        return out.toString(Charsets.ISO_8859_1.name())
    }

    private fun parseRequest(raw: String): Pair<String, Map<String, String>>? {
        val lines = raw.split("\r\n")
        if (lines.isEmpty() || lines[0].isBlank()) return null
        val headers = linkedMapOf<String, String>()
        for (index in 1 until lines.size) {
            val line = lines[index]
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        return lines[0] to headers
    }

    private fun writeHttp(socket: Socket, code: Int, message: String) {
        val body = message.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $code $message\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        writeRaw(socket, head.toByteArray(Charsets.US_ASCII))
        writeRaw(socket, body)
    }

    private fun writeRaw(socket: Socket, bytes: ByteArray) {
        val output = socket.getOutputStream()
        output.write(bytes)
        output.flush()
    }

    private fun closeSocket(socket: Socket) {
        synchronized(sockets) { sockets.remove(socket) }
        try {
            socket.close()
        } catch (_: Exception) {
        }
    }

    override fun close() {
        try {
            server.close()
        } catch (_: Exception) {
        }
        val open = synchronized(sockets) { sockets.toList() }
        open.forEach { closeSocket(it) }
    }
}

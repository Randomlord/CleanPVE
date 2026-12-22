package dev.pocketpve.core

import dev.pocketpve.core.tls.Fingerprints
import dev.pocketpve.core.tls.Pem
import dev.pocketpve.core.tls.PinningTrustManager
import dev.pocketpve.core.tls.UnpinnedCertificateException
import dev.pocketpve.core.tls.findUnpinned
import dev.pocketpve.core.ws.ConsoleRelay
import dev.pocketpve.core.ws.WsCodec
import dev.pocketpve.core.ws.WsFrame
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

class TlsAndWsTest {
    @Test
    fun fingerprintPinAndCa() {
        val leaf = load("leaf.pem").single()
        val ca = load("ca.pem").single()
        val other = load("other-ca.pem").single()
        val fingerprint = Fingerprints.sha256(leaf)
        assertEquals(95, fingerprint.length)
        assertEquals(fingerprint, Fingerprints.normalize("SHA256 Fingerprint=$fingerprint"))
        assertEquals(fingerprint, Fingerprints.normalize(fingerprint.lowercase().replace(":", "")))

        PinningTrustManager(setOf(fingerprint), emptyList()).checkServerTrusted(arrayOf(leaf), "RSA")

        val rejected = assertThrows(UnpinnedCertificateException::class.java) {
            PinningTrustManager(emptySet(), emptyList()).checkServerTrusted(arrayOf(leaf), "RSA")
        }
        assertEquals(fingerprint, rejected.fingerprint)

        PinningTrustManager(emptySet(), listOf(ca)).checkServerTrusted(arrayOf(leaf, ca), "RSA")
        PinningTrustManager(emptySet(), listOf(ca)).checkServerTrusted(arrayOf(leaf), "RSA")

        assertThrows(UnpinnedCertificateException::class.java) {
            PinningTrustManager(emptySet(), listOf(other)).checkServerTrusted(arrayOf(leaf), "RSA")
        }

        val wrapped = SSLException("handshake", CertificateException(rejected))
        assertEquals(fingerprint, findUnpinned(wrapped)?.fingerprint)
    }

    @Test
    fun websocketFramesRoundTripAndAcceptKey() {
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", WsCodec.accept("dGhlIHNhbXBsZSBub25jZQ=="))
        val text = WsFrame(WsCodec.OP_TEXT, "hello".toByteArray())
        val decoded = WsCodec.Decoder().append(WsCodec.encode(text)).single()
        assertEquals("hello", decoded.payload.toString(Charsets.UTF_8))
        assertTrue(decoded.fin)

        val mask = byteArrayOf(1, 2, 3, 4)
        val masked = WsCodec.encode(WsFrame(WsCodec.OP_BINARY, byteArrayOf(9, 8, 7)), mask)
        val binary = WsCodec.Decoder().append(masked).single()
        assertEquals(WsCodec.OP_BINARY, binary.opcode)
        assertArrayEquals(byteArrayOf(9, 8, 7), binary.payload)

        val decoder = WsCodec.Decoder()
        val first = decoder.append(WsCodec.encode(text).copyOf(2))
        assertTrue(first.isEmpty())
        val rest = decoder.append(WsCodec.encode(text).copyOfRange(2, WsCodec.encode(text).size))
        assertEquals("hello", rest.single().payload.toString(Charsets.UTF_8))
    }

    @Test
    fun relayServesAssetsAndEchoesWebSocket() {
        val server = MockWebServer()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                webSocket.send("echo:$text")
            }

            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                webSocket.send(bytes)
            }
        }))
        server.start()
        val relay = ConsoleRelay(
            upstreamRequest = Request.Builder().url(server.url("/up").toString().replace("http://", "ws://")).build(),
            client = OkHttpClient(),
            files = mapOf("/hello.txt" to ConsoleRelay.Asset("text/plain", "hi".toByteArray())),
        )
        relay.start()
        try {
            Socket("127.0.0.1", relay.port).use { socket ->
                socket.getOutputStream().write(
                    "GET /hello.txt HTTP/1.1\r\nHost: 127.0.0.1:${relay.port}\r\nConnection: close\r\n\r\n".toByteArray(),
                )
                val response = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue(response.contains("200"))
                assertTrue(response.contains("hi"))
            }

            Socket("127.0.0.1", relay.port).use { socket ->
                socket.getOutputStream().write(
                    "GET /hello.txt HTTP/1.1\r\nHost: evil.example\r\nConnection: close\r\n\r\n".toByteArray(),
                )
                val response = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue(response.contains("403"))
            }

            val latch = CountDownLatch(1)
            var received: String? = null
            var failure: Throwable? = null
            val local = OkHttpClient()
            local.newWebSocket(
                Request.Builder().url("ws://127.0.0.1:${relay.port}/ws").build(),
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send("hello")
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        received = text
                        latch.countDown()
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        failure = t
                        latch.countDown()
                    }
                },
            )
            assertTrue("relay failure=$failure received=$received", latch.await(8, TimeUnit.SECONDS))
            assertEquals("echo:hello", received)
        } finally {
            relay.close()
            server.shutdown()
        }
    }

    private fun load(name: String): List<X509Certificate> {
        val text = checkNotNull(javaClass.getResourceAsStream("/certs/$name")).readBytes().toString(Charsets.US_ASCII)
        return Pem.parse(text)
    }
}

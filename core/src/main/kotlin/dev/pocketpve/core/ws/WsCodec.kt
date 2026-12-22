package dev.pocketpve.core.ws

import java.security.MessageDigest
import java.util.Base64

data class WsFrame(
    val opcode: Int,
    val payload: ByteArray,
    val fin: Boolean = true,
)

object WsCodec {
    const val OP_CONTINUATION = 0x0
    const val OP_TEXT = 0x1
    const val OP_BINARY = 0x2
    const val OP_CLOSE = 0x8
    const val OP_PING = 0x9
    const val OP_PONG = 0xA

    private const val GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

    fun accept(key: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest((key.trim() + GUID).toByteArray(Charsets.ISO_8859_1))
        return Base64.getEncoder().encodeToString(digest)
    }

    fun encode(frame: WsFrame, maskKey: ByteArray? = null): ByteArray {
        val masked = maskKey != null
        if (masked && maskKey!!.size != 4) error("WebSocket mask key must be 4 bytes")
        val length = frame.payload.size
        val extra = when {
            length <= 125 -> 0
            length <= 65535 -> 2
            else -> 8
        }
        val header = 2 + extra + if (masked) 4 else 0
        val out = ByteArray(header + length)
        out[0] = ((if (frame.fin) 0x80 else 0) or (frame.opcode and 0x0f)).toByte()
        val maskBit = if (masked) 0x80 else 0
        when {
            length <= 125 -> out[1] = (maskBit or length).toByte()
            length <= 65535 -> {
                out[1] = (maskBit or 126).toByte()
                out[2] = ((length ushr 8) and 0xff).toByte()
                out[3] = (length and 0xff).toByte()
            }
            else -> {
                out[1] = (maskBit or 127).toByte()
                var remaining = length.toLong()
                for (index in 7 downTo 0) {
                    out[2 + index] = (remaining and 0xff).toByte()
                    remaining = remaining ushr 8
                }
            }
        }
        var cursor = 2 + extra
        val data = frame.payload.copyOf()
        if (masked) {
            maskKey!!.copyInto(out, cursor)
            cursor += 4
            for (index in data.indices) {
                data[index] = (data[index].toInt() xor (maskKey[index % 4].toInt() and 0xff)).toByte()
            }
        }
        data.copyInto(out, cursor)
        return out
    }

    class Decoder(private val maxPayload: Int = 32 * 1024 * 1024) {
        private var buffer = ByteArray(4096)
        private var length = 0

        fun append(data: ByteArray, offset: Int = 0, count: Int = data.size): List<WsFrame> {
            if (count <= 0) return emptyList()
            ensure(length + count)
            System.arraycopy(data, offset, buffer, length, count)
            length += count
            val frames = ArrayList<WsFrame>()
            var position = 0
            while (true) {
                val parsed = parseAt(position) ?: break
                frames += parsed.frame
                position = parsed.next
            }
            if (position > 0) {
                val remain = length - position
                if (remain > 0) System.arraycopy(buffer, position, buffer, 0, remain)
                length = remain
            }
            return frames
        }

        private fun ensure(needed: Int) {
            if (buffer.size >= needed) return
            var size = buffer.size
            while (size < needed) size *= 2
            buffer = buffer.copyOf(size)
        }

        private data class Parsed(val frame: WsFrame, val next: Int)

        private fun parseAt(position: Int): Parsed? {
            if (length - position < 2) return null
            val first = buffer[position].toInt() and 0xff
            val second = buffer[position + 1].toInt() and 0xff
            val fin = first and 0x80 != 0
            val opcode = first and 0x0f
            val masked = second and 0x80 != 0
            var payloadLength = (second and 0x7f).toLong()
            var cursor = position + 2
            if (payloadLength == 126L) {
                if (length - cursor < 2) return null
                payloadLength = ((buffer[cursor].toInt() and 0xff) shl 8 or (buffer[cursor + 1].toInt() and 0xff)).toLong()
                cursor += 2
            } else if (payloadLength == 127L) {
                if (length - cursor < 8) return null
                payloadLength = 0
                for (index in 0 until 8) {
                    payloadLength = (payloadLength shl 8) or (buffer[cursor + index].toInt() and 0xff).toLong()
                }
                cursor += 8
            }
            if (payloadLength > maxPayload) throw IllegalArgumentException("websocket frame too large")
            val maskLength = if (masked) 4 else 0
            if (length.toLong() - cursor < maskLength + payloadLength) return null
            val mask = if (masked) buffer.copyOfRange(cursor, cursor + 4) else null
            cursor += maskLength
            val payloadEnd = cursor + payloadLength.toInt()
            val payload = buffer.copyOfRange(cursor, payloadEnd)
            if (mask != null) {
                for (index in payload.indices) {
                    payload[index] = (payload[index].toInt() xor (mask[index % 4].toInt() and 0xff)).toByte()
                }
            }
            return Parsed(WsFrame(opcode, payload, fin), payloadEnd)
        }
    }
}

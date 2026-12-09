package com.voluene.monobrowser.handoff

import java.io.ByteArrayOutputStream

/** Length-prefixed framing: handshake frames use a u16 big-endian prefix, transport frames a u32 prefix. */
object Framing {
    const val MAX_HANDSHAKE_FRAME = 1024
    const val MAX_PLAINTEXT = 1024 * 1024
    const val MAX_TRANSPORT_FRAME = MAX_PLAINTEXT + 16

    fun encode(body: ByteArray, prefix: Int): ByteArray {
        val out = ByteArrayOutputStream(prefix + body.size)
        if (prefix == 2) {
            require(body.size <= 0xffff) { "frame too large" }
            out.write(body.size ushr 8)
            out.write(body.size and 0xff)
        } else {
            out.write(body.size ushr 24)
            out.write((body.size ushr 16) and 0xff)
            out.write((body.size ushr 8) and 0xff)
            out.write(body.size and 0xff)
        }
        out.write(body)
        return out.toByteArray()
    }
}

class FrameException(message: String) : Exception(message)

/** Hands out one frame at a time so the caller can switch from handshake to transport framing mid-stream. */
class FrameReader(private var prefix: Int, private var max: Int) {
    private var buffer = ByteArray(0)

    fun switchTo(prefix: Int, max: Int) {
        this.prefix = prefix
        this.max = max
    }

    fun push(chunk: ByteArray, length: Int = chunk.size) {
        buffer += chunk.copyOf(length)
    }

    /** Next complete frame, or null when more bytes are needed. Throws on a zero-length or oversize frame. */
    fun next(): ByteArray? {
        if (buffer.size < prefix) return null
        var length = 0L
        for (i in 0 until prefix) length = (length shl 8) or (buffer[i].toLong() and 0xff)
        if (length == 0L || length > max) throw FrameException("bad frame length")
        if (buffer.size < prefix + length) return null
        val frame = buffer.copyOfRange(prefix, prefix + length.toInt())
        buffer = buffer.copyOfRange(prefix + length.toInt(), buffer.size)
        return frame
    }
}

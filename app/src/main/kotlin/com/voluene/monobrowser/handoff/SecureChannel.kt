package com.voluene.monobrowser.handoff

import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class Identity(val privateKey: ByteArray, val publicKey: ByteArray) {
    val id: String = Pairing.deviceId(publicKey)

    companion object {
        fun create(): Identity = fromPrivate(HandoffCrypto.generatePrivateKey())
        fun fromPrivate(privateKey: ByteArray): Identity = Identity(privateKey, HandoffCrypto.publicKey(privateKey))
    }
}

/** The TCP connect of [SecureChannel.dial] failed (refused, timed out, unreachable): the peer was never reached. Same message as the cause. */
class DialConnectException(cause: IOException) : IOException(cause.message, cause)

enum class ChannelMode(val byte: Int) { SESSION(Pairing.MODE_SESSION), PAIR(Pairing.MODE_PAIR) }

class ChannelInfo(val mode: ChannelMode, val remoteKey: ByteArray, val handshakeHash: ByteArray, val initiator: Boolean) {
    val remoteId: String = Pairing.deviceId(remoteKey)
}

/** What a listening device needs to authorize an incoming handshake. */
interface AcceptHooks {
    val identity: Identity
    /** Current one-time pairing code while a pairing window is open, otherwise null (pair handshakes are refused). */
    fun pairingCode(): String?
    fun isPaired(publicKey: ByteArray): Boolean
    fun onPairFailure() {}
}

/**
 * Authenticated, encrypted channel over a TCP socket: Noise XX handshake (+ pairing psk), then AES-256-GCM frames.
 * Nothing is delivered before the handshake succeeded AND the peer was authorized (session mode: its key is paired;
 * pair mode: it proved knowledge of the one-time pairing code). Twin of channel.ts.
 */
class SecureChannel private constructor(
    private val socket: Socket,
    private val input: InputStream,
    val info: ChannelInfo,
    private val sender: CipherState,
    private val receiver: CipherState,
    private val reader: FrameReader,
) {
    @Volatile private var closed = false
    @Volatile private var lastReceived = System.currentTimeMillis()
    private var pingCounter = 0L
    private var keepalive: ScheduledFuture<*>? = null
    private val writeLock = Any()
    private var onClose: ((Throwable?) -> Unit)? = null

    val isOpen: Boolean get() = !closed
    val remoteAddress: String? get() = (socket.remoteSocketAddress as? InetSocketAddress)?.address?.hostAddress?.substringBefore('%')

    /** Starts the reader thread. [onMessage] runs on that thread, in order. */
    fun start(onMessage: (Message) -> Unit, onClose: (Throwable?) -> Unit) {
        this.onClose = onClose
        socket.soTimeout = 0
        lastReceived = System.currentTimeMillis()
        keepalive = scheduler.scheduleWithFixedDelay({ keepaliveTick() }, KEEPALIVE_MS, KEEPALIVE_MS, TimeUnit.MILLISECONDS)
        Thread({ readLoop(onMessage) }, "handoff-read").apply { isDaemon = true }.start()
    }

    private fun keepaliveTick() {
        if (System.currentTimeMillis() - lastReceived > IDLE_LIMIT_MS) { fail(IOException("idle timeout")); return }
        pingCounter += 1
        sendRaw(Message.Ping(pingCounter))
    }

    private fun readLoop(onMessage: (Message) -> Unit) {
        val buffer = ByteArray(8192)
        try {
            while (!closed) {
                var frame = reader.next()
                while (frame == null) {
                    val count = input.read(buffer)
                    if (count < 0) throw IOException("closed")
                    lastReceived = System.currentTimeMillis()
                    reader.push(buffer, count)
                    frame = reader.next()
                }
                val plaintext = receiver.decryptWithAd(ByteArray(0), frame)
                val message = Protocol.parse(plaintext.decodeToString()) ?: continue // authenticated but malformed/unknown: ignore
                when (message) {
                    is Message.Ping -> sendRaw(Message.Pong(message.n))
                    is Message.Pong -> Unit
                    else -> onMessage(message)
                }
            }
        } catch (e: Throwable) {
            fail(e)
        }
    }

    fun send(message: Message): Boolean = sendRaw(message)

    private fun sendRaw(message: Message): Boolean {
        if (closed) return false
        val body = Protocol.encode(message).toByteArray(Charsets.UTF_8)
        if (body.size > Framing.MAX_PLAINTEXT) return false
        return try {
            synchronized(writeLock) {
                val frame = Framing.encode(sender.encryptWithAd(ByteArray(0), body), 4)
                socket.getOutputStream().apply { write(frame); flush() }
            }
            true
        } catch (e: IOException) {
            fail(e)
            false
        }
    }

    private fun fail(error: Throwable?) {
        if (closed) return
        closed = true
        keepalive?.cancel(false)
        try { socket.close() } catch (_: IOException) {}
        onClose?.invoke(error)
    }

    fun close() = fail(null)

    /** Flushes pending writes, then closes (used after the last pairing message). */
    fun end() {
        if (closed) return
        try { socket.shutdownOutput() } catch (_: IOException) {}
        scheduler.schedule({ close() }, 2, TimeUnit.SECONDS)
    }

    companion object {
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val KEEPALIVE_MS = 20_000L
        private const val IDLE_LIMIT_MS = 60_000L
        private val scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "handoff-keepalive").apply { isDaemon = true } }

        private fun readFrame(input: InputStream, reader: FrameReader): ByteArray {
            val buffer = ByteArray(2048)
            while (true) {
                reader.next()?.let { return it }
                val count = input.read(buffer)
                if (count < 0) throw IOException("closed during handshake")
                reader.push(buffer, count)
            }
        }

        private fun writeFrame(socket: Socket, body: ByteArray) {
            socket.getOutputStream().apply { write(Framing.encode(body, 2)); flush() }
        }

        /** Blocking server-side handshake. Throws on any failure (the socket is closed). */
        fun accept(socket: Socket, hooks: AcceptHooks): SecureChannel {
            try {
                socket.tcpNoDelay = true
                socket.soTimeout = HANDSHAKE_TIMEOUT_MS
                val input = socket.getInputStream()
                val reader = FrameReader(2, Framing.MAX_HANDSHAKE_FRAME)
                val first = readFrame(input, reader)
                if (first.size < 2 || first[0].toInt() != Pairing.PROTOCOL_VERSION) throw HandshakeException("unsupported version")
                val mode = when (first[1].toInt()) { Pairing.MODE_SESSION -> ChannelMode.SESSION; Pairing.MODE_PAIR -> ChannelMode.PAIR; else -> throw HandshakeException("unknown mode") }
                val psk = if (mode == ChannelMode.PAIR) Pairing.pairPsk(hooks.pairingCode() ?: throw HandshakeException("pairing closed")) else null
                val handshake = NoiseHandshake(false, Pairing.prologue(mode.byte), hooks.identity.privateKey, psk)
                handshake.readMessage(first.copyOfRange(2, first.size))
                writeFrame(socket, handshake.writeMessage())
                try {
                    handshake.readMessage(readFrame(input, reader))
                } catch (e: HandshakeException) {
                    if (mode == ChannelMode.PAIR) hooks.onPairFailure()
                    throw e
                }
                val remote = handshake.remoteStatic!!
                if (mode == ChannelMode.SESSION && !hooks.isPaired(remote)) throw HandshakeException("peer not paired")
                val split = handshake.split()
                reader.switchTo(4, Framing.MAX_TRANSPORT_FRAME)
                return SecureChannel(socket, input, ChannelInfo(mode, remote, split.handshakeHash, false), split.send, split.receive, reader)
            } catch (e: Throwable) {
                try { socket.close() } catch (_: IOException) {}
                throw e
            }
        }

        /** Blocking client-side handshake. [verifyRemote] sees the responder's key after message 2, before we reveal ours. */
        fun dial(
            host: String,
            port: Int,
            identity: Identity,
            mode: ChannelMode,
            code: String? = null,
            connectTimeoutMs: Int = 5000,
            ephemeralPrivate: ByteArray? = null,
            verifyRemote: (ByteArray) -> Boolean,
        ): SecureChannel {
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                try { socket.connect(InetSocketAddress(host, port), connectTimeoutMs) } catch (e: IOException) { throw DialConnectException(e) }
                socket.soTimeout = HANDSHAKE_TIMEOUT_MS
                val normalized = if (mode == ChannelMode.PAIR) Pairing.normalizeCode(code ?: "") ?: throw HandshakeException("bad pairing code") else null
                val handshake = NoiseHandshake(true, Pairing.prologue(mode.byte), identity.privateKey, normalized?.let { Pairing.pairPsk(it) }, ephemeralPrivate)
                writeFrame(socket, byteArrayOf(Pairing.PROTOCOL_VERSION.toByte(), mode.byte.toByte()) + handshake.writeMessage())
                val input = socket.getInputStream()
                val reader = FrameReader(2, Framing.MAX_HANDSHAKE_FRAME)
                handshake.readMessage(readFrame(input, reader))
                val remote = handshake.remoteStatic!!
                if (!verifyRemote(remote)) throw HandshakeException("peer not accepted")
                writeFrame(socket, handshake.writeMessage())
                val split = handshake.split()
                reader.switchTo(4, Framing.MAX_TRANSPORT_FRAME)
                return SecureChannel(socket, input, ChannelInfo(mode, remote, split.handshakeHash, true), split.send, split.receive, reader)
            } catch (e: Throwable) {
                try { socket.close() } catch (_: IOException) {}
                throw e
            }
        }
    }
}

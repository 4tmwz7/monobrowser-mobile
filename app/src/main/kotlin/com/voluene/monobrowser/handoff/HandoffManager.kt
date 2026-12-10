package com.voluene.monobrowser.handoff

import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

data class PairedDevice(
    val id: String,
    val name: String,
    /** base64url X25519 public key. */
    val key: String,
    val pairedAt: Long,
    val addrs: List<String> = emptyList(),
    val port: Int? = null,
    val lastSeen: Long? = null,
)

data class DiscoveredService(val id: String, val addrs: List<String>, val port: Int, val pairing: Boolean)

interface Discovery {
    fun publish(id: String, port: Int, pairing: Boolean)
    /** Reports services as they appear/disappear; returns a function that stops this browse. */
    fun browse(onUp: (DiscoveredService) -> Unit, onDown: (String) -> Unit): () -> Unit
    fun stop()
}

enum class PeerState { OFFLINE, FOUND, CONNECTING, ONLINE }

data class PeerView(val id: String, val name: String, val platform: String?, val state: PeerState, val caps: List<String>, val lastSeen: Long?)

data class PairRequest(val remoteId: String, val name: String, val platform: String, val sas: String)

interface HandoffListener {
    fun onPeersChanged() {}
    fun onStateChanged() {}
    fun onMessage(peerId: String, message: Message) {}
    fun onPeerConnected(peerId: String) {}
    fun onPeerDisconnected(peerId: String) {}
    /** We show the QR/code: the user must accept or reject [request] by calling [decide]. */
    fun onPairRequest(request: PairRequest, decide: (Boolean) -> Unit) { decide(false) }
    fun onPairDone(ok: Boolean, name: String) {}
}

class HandoffException(message: String) : Exception(message)

/**
 * Listener, discovery, paired devices, pairing windows and live authenticated connections. No Android classes:
 * unit-tested on the JVM with sockets and a fake [Discovery]. Callbacks run on background threads. Twin of manager.ts.
 */
class HandoffManager(
    val identity: Identity,
    private val platform: String,
    private val appVersion: String,
    private val deviceName: () -> String,
    initialDevices: List<PairedDevice>,
    private val onDevicesChanged: (List<PairedDevice>) -> Unit,
    private val discovery: Discovery,
    private val localAddresses: () -> List<String>,
    private val preferredPort: Int = 0,
    private val onPortChosen: (Int) -> Unit = {},
    private val addressFilter: (String) -> Boolean = Pairing::isUsableAddress,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Live(val channel: SecureChannel, @Volatile var hello: Message.Hello? = null)
    private class PairingWindow(val code: String, val expiresAt: Long, var failures: Int = 0, var timer: ScheduledFuture<*>? = null)

    private val lock = Any()
    private var devices: MutableList<PairedDevice> = initialDevices.toMutableList()
    private var server: ServerSocket? = null
    private var port = 0
    private val live = HashMap<String, Live>()
    private val services = HashMap<String, DiscoveredService>()
    private val connecting = HashSet<String>()
    private val reconnect = HashMap<String, Pair<ScheduledFuture<*>, Long>>()
    private var pairing: PairingWindow? = null
    private var stopBrowse: (() -> Unit)? = null
    private var pendingSockets = 0
    private val listeners = CopyOnWriteArrayList<HandoffListener>()
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "handoff-manager").apply { isDaemon = true } }
    /** Blocking work (dialing) never runs on [scheduler], which only handles timers. */
    private val io = Executors.newCachedThreadPool { r -> Thread(r, "handoff-io").apply { isDaemon = true } }

    fun addListener(listener: HandoffListener) { listeners += listener }
    fun removeListener(listener: HandoffListener) { listeners -= listener }
    private fun emitPeers() = listeners.forEach { it.onPeersChanged() }
    private fun emitState() = listeners.forEach { it.onStateChanged() }

    val enabled: Boolean get() = synchronized(lock) { server != null }
    val listenPort: Int get() = synchronized(lock) { port }
    val pairingOpen: Boolean get() = synchronized(lock) { pairing != null }
    val pairingCode: String? get() = synchronized(lock) { pairing?.code }
    fun pairedDevices(): List<PairedDevice> = synchronized(lock) { devices.toList() }

    // ---- lifecycle ----

    fun enable() {
        synchronized(lock) {
            if (server != null) return
            val socket = try { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(preferredPort)) } } catch (e: IOException) { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(0)) } }
            server = socket
            port = socket.localPort
        }
        onPortChosen(port)
        Thread({ acceptLoop(server!!) }, "handoff-accept").apply { isDaemon = true }.start()
        publish()
        synchronized(lock) {
            stopBrowse = discovery.browse({ onServiceUp(it) }, { onServiceDown(it) })
        }
        emitState()
    }

    fun disable() {
        cancelPairing()
        val toClose: List<Live>
        synchronized(lock) {
            stopBrowse?.invoke()
            stopBrowse = null
            reconnect.values.forEach { it.first.cancel(false) }
            reconnect.clear()
            toClose = live.values.toList()
            live.clear()
            services.clear()
            try { server?.close() } catch (_: IOException) {}
            server = null
            port = 0
        }
        discovery.stop()
        toClose.forEach { it.channel.close() }
        emitState()
        emitPeers()
    }

    private fun publish() {
        val p: Int
        val pairingNow: Boolean
        synchronized(lock) { if (server == null) return; p = port; pairingNow = pairing != null }
        discovery.publish(identity.id, p, pairingNow)
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val client = try { socket.accept() } catch (e: IOException) { return }
            val allowed = synchronized(lock) { if (pendingSockets >= MAX_PENDING_SOCKETS) false else { pendingSockets++; true } }
            if (!allowed) { try { client.close() } catch (_: IOException) {}; continue }
            Thread({ handleIncoming(client) }, "handoff-handshake").apply { isDaemon = true }.start()
        }
    }

    private fun handleIncoming(socket: Socket) {
        val channel = try {
            SecureChannel.accept(socket, acceptHooks)
        } catch (e: Throwable) {
            return
        } finally {
            synchronized(lock) { pendingSockets-- }
        }
        if (channel.info.mode == ChannelMode.PAIR) adoptPairing(channel) else adopt(channel)
    }

    private val acceptHooks = object : AcceptHooks {
        override val identity: Identity get() = this@HandoffManager.identity
        override fun pairingCode(): String? = synchronized(lock) { pairing?.takeIf { now() < it.expiresAt }?.code }
        override fun isPaired(publicKey: ByteArray): Boolean = synchronized(lock) { devices.any { it.id == Pairing.deviceId(publicKey) && it.key == Pairing.toBase64Url(publicKey) } }
        override fun onPairFailure() {
            val close = synchronized(lock) { pairing?.let { it.failures += 1; it.failures >= PAIRING_MAX_FAILURES } ?: false }
            if (close) cancelPairing()
        }
    }

    // ---- paired devices ----

    private fun findDevice(id: String): PairedDevice? = devices.firstOrNull { it.id == id }

    private fun save() {
        val snapshot = synchronized(lock) { devices.toList() }
        onDevicesChanged(snapshot)
        emitPeers()
    }

    private fun updateDevice(id: String, change: (PairedDevice) -> PairedDevice) {
        synchronized(lock) {
            val index = devices.indexOfFirst { it.id == id }
            if (index >= 0) devices[index] = change(devices[index])
        }
    }

    fun renameDevice(id: String, name: String) {
        updateDevice(id) { it.copy(name = Pairing.sanitizeName(name, it.name)) }
        save()
    }

    fun forgetDevice(id: String) {
        val channel: SecureChannel?
        synchronized(lock) {
            devices.removeAll { it.id == id }
            channel = live.remove(id)?.channel
            reconnect.remove(id)?.first?.cancel(false)
        }
        channel?.close()
        save()
    }

    private fun addDevice(key: ByteArray, name: String, addrs: List<String>, port: Int?): PairedDevice {
        val id = Pairing.deviceId(key)
        val added: PairedDevice
        val isNew: Boolean
        synchronized(lock) {
            val existing = findDevice(id)
            if (existing != null) {
                added = existing.copy(name = Pairing.sanitizeName(name, existing.name))
                devices[devices.indexOf(existing)] = added
                isNew = false
            } else {
                added = PairedDevice(id, Pairing.sanitizeName(name), Pairing.toBase64Url(key), now(), addrs, port, now())
                devices += added
                isNew = true
            }
        }
        save()
        if (isNew) maybeAutoConnect(id)
        return added
    }

    fun peers(): List<PeerView> = synchronized(lock) {
        devices.map { device ->
            val l = live[device.id]
            val hello = l?.hello
            val state = when {
                hello != null -> PeerState.ONLINE
                device.id in connecting || l != null -> PeerState.CONNECTING
                device.id in services -> PeerState.FOUND
                else -> PeerState.OFFLINE
            }
            PeerView(device.id, device.name, hello?.platform, state, hello?.caps ?: emptyList(), device.lastSeen)
        }
    }

    fun isOnline(id: String): Boolean = synchronized(lock) { live[id]?.hello != null }
    fun peerHello(id: String): Message.Hello? = synchronized(lock) { live[id]?.hello }

    // ---- pairing: QR-code side ----

    fun startPairing(): PairingOffer {
        check(enabled) { "handoff is not enabled" }
        cancelPairing()
        val code = Pairing.generateCode()
        val window = PairingWindow(code, now() + PAIRING_WINDOW_MS)
        window.timer = scheduler.schedule({ cancelPairing() }, PAIRING_WINDOW_MS, TimeUnit.MILLISECONDS)
        synchronized(lock) { pairing = window }
        publish()
        emitState()
        return PairingOffer(identity.id, deviceName(), identity.publicKey, code, listenPort, localAddresses().filter(addressFilter))
    }

    fun cancelPairing() {
        val window = synchronized(lock) { pairing.also { pairing = null } } ?: return
        window.timer?.cancel(false)
        publish()
        emitState()
    }

    // ---- pairing: scanner / code side ----

    /** Result of [pairWithOffer]/[pairWithCode]: the new device. SAS shown to the user is reported through [onSas]. */
    fun pairWithOffer(offer: PairingOffer, onSas: (String) -> Unit = {}): PairedDevice =
        pairVia(offer.addrs.map { it to offer.port }, offer.code, onSas) { it.contentEquals(offer.key) }

    /** Typed-code pairing: tries every service that currently advertises an open pairing window. */
    fun pairWithCode(input: String, searchMs: Long = 6000, onSas: (String) -> Unit = {}): PairedDevice {
        val code = Pairing.normalizeCode(input) ?: throw HandoffException("bad pairing code")
        val found = java.util.concurrent.ConcurrentHashMap<String, DiscoveredService>()
        val stop = discovery.browse({ if (it.pairing && it.id != identity.id) found[it.id] = it }, {})
        try {
            val deadline = now() + searchMs
            var lastError: Throwable = HandoffException("no device is showing a pairing code")
            val tried = HashSet<String>()
            while (now() < deadline) {
                for (service in found.values.toList()) {
                    if (!tried.add(service.id)) continue
                    try {
                        return pairVia(service.addrs.map { it to service.port }, code, onSas) { true }
                    } catch (e: Throwable) {
                        lastError = e
                    }
                }
                Thread.sleep(250)
            }
            throw lastError
        } finally {
            stop()
        }
    }

    private fun pairVia(candidates: List<Pair<String, Int>>, code: String, onSas: (String) -> Unit, verifyKey: (ByteArray) -> Boolean): PairedDevice {
        var lastError: Throwable = HandoffException("no reachable address")
        for ((host, port) in candidates) {
            val channel = try {
                SecureChannel.dial(host, port, identity, ChannelMode.PAIR, code, verifyRemote = verifyKey)
            } catch (e: Throwable) {
                lastError = e
                continue
            }
            val result = java.util.concurrent.LinkedBlockingQueue<Any>()
            var hello: Message.Hello? = null
            var confirmed = false
            // The confirm and the responder's hello can arrive in either order; wait for both before storing.
            fun completeIfReady() {
                val h = hello ?: return
                if (confirmed) result.put(addDevice(channel.info.remoteKey, h.name, listOf(host), port))
            }
            channel.start({ message ->
                when (message) {
                    is Message.Hello -> if (hello == null) { hello = message; completeIfReady() }
                    is Message.PairConfirm -> {
                        if (!message.ok) result.put(HandoffException("pairing was declined"))
                        else { confirmed = true; completeIfReady() }
                    }
                    else -> Unit
                }
            }, { result.offer(HandoffException("pairing was declined")) })
            channel.send(helloMessage())
            onSas(Pairing.shortAuthString(channel.info.handshakeHash))
            val outcome = result.poll(120, TimeUnit.SECONDS) ?: HandoffException("pairing timed out")
            if (outcome is PairedDevice) { channel.end(); return outcome }
            channel.close()
            throw outcome as Throwable
        }
        throw lastError
    }

    // ---- connections ----

    private fun helloMessage() = Message.Hello(Pairing.PROTOCOL_VERSION, Pairing.sanitizeName(deviceName()), platform, appVersion, CAPS)

    private fun adopt(channel: SecureChannel) {
        val id = channel.info.remoteId
        val entry = Live(channel)
        val replaced: Live?
        synchronized(lock) {
            val existing = live[id]
            if (existing != null && existing.channel.isOpen && existing.hello != null) {
                // Two simultaneous connections: keep the one initiated by the lexicographically smaller device id.
                val keepNew = if (channel.info.initiator) identity.id < id else id < identity.id
                if (!keepNew) { channel.close(); return }
            }
            replaced = existing
            live[id] = entry
        }
        replaced?.channel?.close()
        val helloTimer = scheduler.schedule({ channel.close() }, HELLO_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        channel.start({ message ->
            if (message is Message.Hello) {
                if (entry.hello != null || message.v != Pairing.PROTOCOL_VERSION) { channel.close(); return@start }
                entry.hello = message
                helloTimer.cancel(false)
                updateDevice(id) { it.copy(lastSeen = now()) }
                emitPeers()
                listeners.forEach { it.onPeerConnected(id) }
            } else if (entry.hello != null) {
                listeners.forEach { it.onMessage(id, message) }
            }
        }, {
            helloTimer.cancel(false)
            val wasCurrent = synchronized(lock) { (live[id] === entry).also { if (it) live.remove(id) } }
            if (wasCurrent) {
                emitPeers()
                listeners.forEach { it.onPeerDisconnected(id) }
                scheduleReconnect(id)
            }
        })
        channel.send(helloMessage())
    }

    private fun adoptPairing(channel: SecureChannel) {
        // We are the QR/code side: the window is single-use whatever happens next.
        cancelPairing()
        var hello: Message.Hello? = null
        val timer = scheduler.schedule({ channel.close() }, 120, TimeUnit.SECONDS)
        // Send our hello before the reader starts: the peer may answer our hello with the confirm immediately,
        // and it must never see the confirm before the name/platform it carries.
        channel.send(helloMessage())
        channel.start({ message ->
            if (message is Message.Hello && hello == null) {
                hello = message
                val request = PairRequest(channel.info.remoteId, message.name, message.platform, Pairing.shortAuthString(channel.info.handshakeHash))
                var decided = false
                val decideLock = Any()
                val decide: (Boolean) -> Unit = decide@{ ok ->
                    synchronized(decideLock) { if (decided) return@decide; decided = true }
                    channel.send(Message.PairConfirm(ok))
                    if (ok) addDevice(channel.info.remoteKey, message.name, listOfNotNull(channel.remoteAddress), null)
                    channel.end()
                    listeners.forEach { it.onPairDone(ok, message.name) }
                }
                if (listeners.isEmpty()) decide(false) else listeners.first().onPairRequest(request, decide)
            }
        }, { timer.cancel(false) })
    }

    private fun candidateAddresses(device: PairedDevice): List<Pair<String, Int>> {
        val service = synchronized(lock) { services[device.id] }
        val out = LinkedHashSet<Pair<String, Int>>()
        fun add(host: String, port: Int?) { if (port != null && addressFilter(host)) out += host to port }
        service?.addrs?.forEach { add(it, service.port) }
        device.addrs.forEach { add(it, device.port) }
        return out.toList()
    }

    /** Dials a paired device and waits for the hello (no-op when already online). Blocking. */
    fun connect(id: String) {
        val device = synchronized(lock) {
            if (server == null) throw HandoffException("handoff disabled")
            findDevice(id) ?: throw HandoffException("unknown device")
        }
        if (isOnline(id)) return
        synchronized(lock) { if (!connecting.add(id)) return }
        emitPeers()
        try {
            val key = Pairing.fromBase64Url(device.key, 32)!!
            var lastError: Throwable = HandoffException("device not reachable")
            for ((host, port) in candidateAddresses(device)) {
                val channel = try {
                    SecureChannel.dial(host, port, identity, ChannelMode.SESSION, verifyRemote = { it.contentEquals(key) })
                } catch (e: Throwable) {
                    lastError = e
                    continue
                }
                updateDevice(id) { it.copy(addrs = (listOf(host) + it.addrs.filter { a -> a != host }).take(4), port = port) }
                adopt(channel)
                val deadline = now() + HELLO_TIMEOUT_MS + 1000
                while (now() < deadline && channel.isOpen && !isOnline(id)) Thread.sleep(20)
                if (isOnline(id)) return
                lastError = HandoffException("connection closed")
            }
            throw lastError
        } finally {
            synchronized(lock) { connecting.remove(id) }
            emitPeers()
        }
    }

    fun send(id: String, message: Message): Boolean {
        val entry = synchronized(lock) { live[id] } ?: return false
        return entry.hello != null && entry.channel.send(message)
    }

    fun closePeer(id: String) { synchronized(lock) { live[id] }?.channel?.close() }

    // ---- discovery + reconnect ----

    private fun onServiceUp(service: DiscoveredService) {
        if (service.id == identity.id) return
        val paired: Boolean
        synchronized(lock) {
            services[service.id] = service
            paired = findDevice(service.id) != null
        }
        if (paired) {
            updateDevice(service.id) { it.copy(lastSeen = now()) }
            emitPeers()
            maybeAutoConnect(service.id)
        }
    }

    private fun onServiceDown(id: String) {
        synchronized(lock) { services.remove(id) }
        emitPeers()
    }

    /** The device with the smaller id dials; the other waits (or dials on demand through [connect]). */
    private fun maybeAutoConnect(id: String) {
        val skip = synchronized(lock) { server == null || live[id]?.hello != null || id in connecting }
        if (skip || identity.id >= id) return
        io.execute {
            try { connect(id); synchronized(lock) { reconnect.remove(id) } } catch (e: Throwable) { scheduleReconnect(id) }
        }
    }

    private fun scheduleReconnect(id: String) {
        synchronized(lock) {
            if (server == null || findDevice(id) == null || identity.id >= id || id !in services) return
            val previous = reconnect[id]
            previous?.first?.cancel(false)
            val delay = minOf(60_000L, if (previous != null) previous.second * 2 else 2000L)
            val future = scheduler.schedule({
                synchronized(lock) { reconnect.remove(id) }
                val still = synchronized(lock) { id in services }
                if (still) io.execute { try { connect(id) } catch (e: Throwable) { scheduleReconnect(id) } }
            }, delay, TimeUnit.MILLISECONDS)
            reconnect[id] = future to delay
        }
    }

    private companion object {
        const val PAIRING_WINDOW_MS = 5 * 60_000L
        const val PAIRING_MAX_FAILURES = 3
        const val HELLO_TIMEOUT_MS = 5000L
        const val MAX_PENDING_SOCKETS = 8
        val CAPS = listOf("tabs", "handoff", "cobrowse")
    }
}

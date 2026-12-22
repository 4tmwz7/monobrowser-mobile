package com.voluene.monobrowser.handoff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/** In-memory "mDNS": every device sees the services published by the others. */
class FakeNet {
    private class Published(val id: String, val port: Int, val pairing: Boolean, val callback: String?)
    private val published = HashMap<String, Published>()
    private class Watcher(val self: String, val view: (DiscoveredService) -> DiscoveredService, val up0: (DiscoveredService) -> Unit, val down: (String) -> Unit) {
        fun up(service: DiscoveredService) = up0(service)
    }
    private val watchers = CopyOnWriteArrayList<Watcher>()

    /** The `cb` TXT value [id] currently publishes. */
    fun callbackOf(id: String): String? = synchronized(published) { published[id]?.callback }

    /** Every non-empty `cb` value [id] ever published, in order (the dial back can withdraw it before a test looks). */
    fun callbacksSeen(id: String): List<String> = synchronized(published) { seen.filter { it.first == id }.map { it.second } }
    private val seen = ArrayList<Pair<String, String>>()

    /** [view] rewrites what this device sees of the others (e.g. a dead port: "cannot reach that device"). */
    fun discovery(self: String, view: (DiscoveredService) -> DiscoveredService = { it }) = object : Discovery {
        override fun publish(id: String, port: Int, pairing: Boolean, callback: String?) {
            synchronized(published) { published[id] = Published(id, port, pairing, callback); if (callback != null) seen += id to callback }
            watchers.filter { it.self != id }.forEach { it.up(it.view(DiscoveredService(id, listOf("127.0.0.1"), port, pairing, callback))) }
        }
        override fun browse(onUp: (DiscoveredService) -> Unit, onDown: (String) -> Unit): () -> Unit {
            val watcher = Watcher(self, view, onUp, onDown)
            watchers += watcher
            synchronized(published) { published.values.toList() }.filter { it.id != self }.forEach { onUp(view(DiscoveredService(it.id, listOf("127.0.0.1"), it.port, it.pairing, it.callback))) }
            return { watchers -= watcher }
        }
        override fun stop() {
            synchronized(published) { published.remove(self) }
            watchers.filter { it.self != self }.forEach { it.down(self) }
        }
    }
}

class TestDevice(
    net: FakeNet, val name: String, platform: String = "desktop", initial: List<PairedDevice> = emptyList(),
    val identity: Identity = Identity.create(),
    view: (DiscoveredService) -> DiscoveredService = { it },
    callbackWaitMs: Long = 60_000, fallbackDialDelayMs: Long = 5000, reconnectBaseMs: Long = 2000,
) {
    @Volatile var saved: List<PairedDevice> = initial
    val received = CopyOnWriteArrayList<Message>()
    @Volatile var autoDecision: Boolean? = true
    val manager = HandoffManager(
        identity, platform, "test", { name }, initial, { saved = it }, net.discovery(identity.id, view), { listOf("127.0.0.1") },
        addressFilter = { true },
        callbackWaitMs = callbackWaitMs, fallbackDialDelayMs = fallbackDialDelayMs, reconnectBaseMs = reconnectBaseMs,
    ).also { m ->
        m.addListener(object : HandoffListener {
            override fun onMessage(peerId: String, message: Message) { received += message }
            override fun onPairRequest(request: PairRequest, decide: (Boolean) -> Unit) { decide(autoDecision ?: false) }
        })
    }
}

fun waitFor(label: String, ms: Long = 4000, predicate: () -> Boolean) {
    val start = System.currentTimeMillis()
    while (!predicate()) {
        if (System.currentTimeMillis() - start > ms) fail("timeout: $label")
        Thread.sleep(10)
    }
}

class HandoffManagerTest {
    private fun pairUp(net: FakeNet): Triple<TestDevice, TestDevice, PairedDevice> {
        val desk = TestDevice(net, "Desk")
        val phone = TestDevice(net, "Phone", "android")
        desk.manager.enable(); phone.manager.enable()
        val offer = desk.manager.startPairing()
        val device = phone.manager.pairWithOffer(offer)
        return Triple(desk, phone, device)
    }

    @Test fun qrPairingStoresKeysOnBothSidesAndConsumesTheCode() {
        val net = FakeNet()
        val (desk, phone, device) = pairUp(net)
        try {
            assertEquals(desk.identity.id, device.id)
            assertEquals("Desk", device.name)
            waitFor("desk store") { desk.saved.size == 1 }
            assertEquals(phone.identity.id, desk.saved[0].id)
            assertEquals("Phone", desk.saved[0].name)
            assertFalse(desk.manager.pairingOpen)
            val third = TestDevice(net, "Third")
            third.manager.enable()
            try {
                third.manager.pairWithOffer(PairingOffer(desk.identity.id, "Desk", desk.identity.publicKey, "ABCDEFGHJKMN", desk.manager.listenPort, listOf("127.0.0.1")))
                fail("the one-time code must not work twice")
            } catch (_: Exception) {}
            third.manager.disable()
        } finally { desk.manager.disable(); phone.manager.disable() }
    }

    @Test fun pairingDeclinedOnTheQrSideStoresNothing() {
        val net = FakeNet()
        val desk = TestDevice(net, "Desk"); val phone = TestDevice(net, "Phone", "android")
        desk.manager.enable(); phone.manager.enable()
        desk.autoDecision = false
        val offer = desk.manager.startPairing()
        try { phone.manager.pairWithOffer(offer); fail() } catch (_: Exception) {}
        assertTrue(desk.saved.isEmpty()); assertTrue(phone.saved.isEmpty())
        desk.manager.disable(); phone.manager.disable()
    }

    @Test fun typedCodePairingFindsTheDeviceAndAWrongCodeIsRefused() {
        val net = FakeNet()
        val desk = TestDevice(net, "Desk"); val phone = TestDevice(net, "Phone", "android")
        desk.manager.enable(); phone.manager.enable()
        val offer = desk.manager.startPairing()
        try { phone.manager.pairWithCode("0000-0000-0000", 600); fail() } catch (_: Exception) {}
        val device = phone.manager.pairWithCode(offer.code.lowercase())
        assertEquals(desk.identity.id, device.id)
        desk.manager.disable(); phone.manager.disable()
    }

    @Test fun pairingAbortsWhenTheQrKeyDoesNotMatchTheResponder() {
        val net = FakeNet()
        val desk = TestDevice(net, "Desk"); val phone = TestDevice(net, "Phone", "android")
        desk.manager.enable(); phone.manager.enable()
        val offer = desk.manager.startPairing()
        val impostor = Identity.create()
        try { phone.manager.pairWithOffer(PairingOffer(impostor.id, "X", impostor.publicKey, offer.code, offer.port, offer.addrs)); fail() } catch (_: Exception) {}
        assertTrue(phone.saved.isEmpty())
        desk.manager.disable(); phone.manager.disable()
    }

    @Test fun pairedDevicesConnectAutomaticallyAndExchangeMessages() {
        val net = FakeNet()
        val (desk, phone, _) = pairUp(net)
        try {
            waitFor("online") { desk.manager.isOnline(phone.identity.id) && phone.manager.isOnline(desk.identity.id) }
            assertEquals(PeerState.ONLINE, desk.manager.peers()[0].state)
            assertEquals("android", desk.manager.peers()[0].platform)
            assertTrue(desk.manager.send(phone.identity.id, Message.TabsGet("r1")))
            waitFor("message") { phone.received.size == 1 }
            assertTrue(phone.received[0] is Message.TabsGet)
            phone.manager.forgetDevice(desk.identity.id)
            waitFor("closed after forget") { !desk.manager.isOnline(phone.identity.id) }
        } finally { desk.manager.disable(); phone.manager.disable() }
    }

    @Test fun anUnpairedDeviceIsRejectedInSessionMode() {
        val net = FakeNet()
        val (desk, phone, _) = pairUp(net)
        try {
            val fake = PairedDevice(desk.identity.id, "Desk", Pairing.toBase64Url(desk.identity.publicKey), 0, listOf("127.0.0.1"), desk.manager.listenPort)
            val lonely = TestDevice(net, "Lonely", initial = listOf(fake))
            lonely.manager.enable()
            try { lonely.manager.connect(desk.identity.id); fail() } catch (_: Exception) {}
            assertFalse(desk.manager.isOnline(lonely.identity.id))
            lonely.manager.disable()
        } finally { desk.manager.disable(); phone.manager.disable() }
    }

    @Test fun disabledManagersDoNotListen() {
        val net = FakeNet()
        val desk = TestDevice(net, "Desk")
        assertFalse(desk.manager.enabled)
        try { desk.manager.startPairing(); fail() } catch (_: IllegalStateException) {}
        desk.manager.enable()
        val port = desk.manager.listenPort
        desk.manager.disable()
        try { Socket("127.0.0.1", port).close(); fail("still listening") } catch (_: java.io.IOException) {}
    }

    /** An offer whose listener the scanner cannot reach (dead port 1 on loopback): its dial is refused at once. */
    private fun unreachable(offer: PairingOffer) = PairingOffer(offer.id, offer.name, offer.key, offer.code, 1, offer.addrs)

    private fun <T> inThread(block: () -> T): java.util.concurrent.Future<T> {
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r).apply { isDaemon = true } }
        return executor.submit<T>(block).also { executor.shutdown() }
    }

    @Test fun aScannerThatCannotDialIsDialedBackWithTheCodeOnlyAdvertisedAsATag() {
        val net = FakeNet()
        val desk = TestDevice(net, "Desk"); val phone = TestDevice(net, "Phone", "android")
        desk.manager.enable(); phone.manager.enable()
        try {
            val offer = desk.manager.startPairing()
            val call = inThread { phone.manager.pairWithOffer(unreachable(offer)) }
            waitFor("callback advertised") { net.callbacksSeen(phone.identity.id).isNotEmpty() }
            val tag = net.callbacksSeen(phone.identity.id).first()
            assertEquals(Pairing.callbackTag(offer.code), tag)
            assertFalse("the code itself is never advertised", tag.contains(offer.code, ignoreCase = true))
            val device = call.get(10, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(desk.identity.id, device.id)
            assertEquals("Desk", device.name)
            waitFor("desk store") { desk.saved.size == 1 }
            assertEquals(phone.identity.id, desk.saved[0].id)
            assertEquals("Phone", desk.saved[0].name)
            assertEquals("the dialed service's port is stored", phone.manager.listenPort, desk.saved[0].port)
            assertEquals(listOf(desk.identity.id), phone.saved.map { it.id })
            assertFalse(desk.manager.pairingOpen)
            assertNull("the callback tag is withdrawn", net.callbackOf(phone.identity.id))
        } finally { desk.manager.disable(); phone.manager.disable() }
    }

    @Test fun aDeclinedCallbackPairingRejectsTheWaitingCall() {
        val net = FakeNet()
        val desk = TestDevice(net, "Desk"); val phone = TestDevice(net, "Phone", "android")
        desk.manager.enable(); phone.manager.enable()
        desk.autoDecision = false
        try {
            val offer = desk.manager.startPairing()
            val call = inThread { phone.manager.pairWithOffer(unreachable(offer)) }
            try { call.get(10, java.util.concurrent.TimeUnit.SECONDS); fail() } catch (e: java.util.concurrent.ExecutionException) {
                assertTrue(e.cause!!.message!!.contains("declined"))
            }
            assertTrue(desk.saved.isEmpty()); assertTrue(phone.saved.isEmpty())
            assertNull(net.callbackOf(phone.identity.id))
        } finally { desk.manager.disable(); phone.manager.disable() }
    }

    @Test fun typedCodePairingWorksThroughTheCallbackWhenNoServiceIsReachable() {
        val net = FakeNet()
        val desk = TestDevice(net, "Desk")
        val phone = TestDevice(net, "Phone", "android", view = { if (it.pairing) it.copy(port = 1) else it })
        desk.manager.enable(); phone.manager.enable()
        try {
            val offer = desk.manager.startPairing()
            val call = inThread { phone.manager.pairWithCode(offer.code.lowercase(), 400) }
            val device = call.get(10, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(desk.identity.id, device.id)
            waitFor("desk store") { desk.saved.size == 1 }
        } finally { desk.manager.disable(); phone.manager.disable() }
    }

    @Test fun theCallbackWaitFailsWithTheOriginalDialErrorOnTimeoutAndOnCancel() {
        val net = FakeNet()
        val desk = TestDevice(net, "Desk")
        val phone = TestDevice(net, "Phone", "android", callbackWaitMs = 300)
        desk.manager.enable(); phone.manager.enable()
        try {
            val offer = unreachable(desk.manager.startPairing())
            desk.manager.cancelPairing() // nobody will call back: the code's owner has no window
            try { phone.manager.pairWithOffer(offer); fail() } catch (e: Exception) {
                assertTrue(e.toString(), e is DialConnectException)
            }
            assertNull(net.callbackOf(phone.identity.id))
        } finally { desk.manager.disable(); phone.manager.disable() }
        val slow = TestDevice(net, "Slow", "android")
        slow.manager.enable()
        try {
            val call = inThread { slow.manager.pairWithOffer(offer0(slow)) }
            waitFor("callback advertised") { net.callbackOf(slow.identity.id) != null }
            slow.manager.cancelPairing()
            try { call.get(5, java.util.concurrent.TimeUnit.SECONDS); fail() } catch (e: java.util.concurrent.ExecutionException) {
                assertTrue(e.cause.toString(), e.cause is DialConnectException)
            }
            assertNull(net.callbackOf(slow.identity.id))
        } finally { slow.manager.disable() }
    }

    private fun offer0(device: TestDevice): PairingOffer {
        val other = Identity.create()
        return PairingOffer(other.id, "X", other.publicKey, Pairing.generateCode(), 1, listOf("127.0.0.1"))
    }

    @Test fun aCallbackFromTheWrongDeviceIsIgnoredWhileWaiting() {
        val net = FakeNet()
        val desk = TestDevice(net, "Desk"); val phone = TestDevice(net, "Phone", "android")
        desk.manager.enable(); phone.manager.enable()
        try {
            val offer = desk.manager.startPairing()
            val impostor = Identity.create()
            // Right code, but the offer says the owner is somebody else: its callback must not be accepted.
            val wrongOwner = PairingOffer(impostor.id, "X", impostor.publicKey, offer.code, 1, listOf("127.0.0.1"))
            val call = inThread { phone.manager.pairWithOffer(wrongOwner) }
            try { call.get(2, java.util.concurrent.TimeUnit.SECONDS); fail() } catch (_: java.util.concurrent.TimeoutException) {}
            assertTrue(phone.saved.isEmpty())
            phone.manager.cancelPairing()
            try { call.get(5, java.util.concurrent.TimeUnit.SECONDS); fail() } catch (_: java.util.concurrent.ExecutionException) {}
        } finally { desk.manager.disable(); phone.manager.disable() }
    }

    @Test fun theLargerIdDialsAfterTheDelayWhenTheSmallerCannotReachIt() {
        val net = FakeNet()
        val first = Identity.create(); val second = Identity.create()
        val (small, large) = if (first.id < second.id) first to second else second to first
        fun entry(of: Identity, name: String, port: Int?) =
            PairedDevice(of.id, name, Pairing.toBase64Url(of.publicKey), 0, if (port != null) listOf("127.0.0.1") else emptyList(), port)
        // The smaller device sees the larger one on a dead port (and has it stored there): its dial always fails.
        val smallDev = TestDevice(net, "Small", initial = listOf(entry(large, "Large", 1)), identity = small, view = { it.copy(port = 1) })
        val largeDev = TestDevice(net, "Large", initial = listOf(entry(small, "Small", null)), identity = large, fallbackDialDelayMs = 300)
        smallDev.manager.enable(); largeDev.manager.enable()
        try {
            Thread.sleep(150)
            assertFalse("the larger id waits before dialing", largeDev.manager.isOnline(small.id))
            waitFor("both online") { smallDev.manager.isOnline(large.id) && largeDev.manager.isOnline(small.id) }
            assertTrue(smallDev.manager.send(large.id, Message.TabsGet("r1")))
            waitFor("message") { largeDev.received.size == 1 }
        } finally { smallDev.manager.disable(); largeDev.manager.disable() }
    }

    @Test fun bothDevicesDialingAtOnceStillEndWithOneConnection() {
        val net = FakeNet()
        val first = Identity.create(); val second = Identity.create()
        fun entry(of: Identity) = PairedDevice(of.id, "P", Pairing.toBase64Url(of.publicKey), 0)
        val a = TestDevice(net, "A", initial = listOf(entry(second)), identity = first, fallbackDialDelayMs = 0)
        val b = TestDevice(net, "B", initial = listOf(entry(first)), identity = second, fallbackDialDelayMs = 0)
        a.manager.enable(); b.manager.enable()
        try {
            waitFor("both online") { a.manager.isOnline(second.id) && b.manager.isOnline(first.id) }
            Thread.sleep(500)
            assertTrue(a.manager.isOnline(second.id)); assertTrue(b.manager.isOnline(first.id))
        } finally { a.manager.disable(); b.manager.disable() }
    }

    @Test fun thePairingAnswerIsNotSentOnTheCallersThread() {
        val net = FakeNet()
        val desk = TestDevice(net, "Desk"); val phone = TestDevice(net, "Phone", "android")
        val answered = java.util.concurrent.CompletableFuture<Thread>()
        desk.manager.addListener(object : HandoffListener {
            // What follows the answer runs where it was sent.
            override fun onPairDone(ok: Boolean, name: String) { answered.complete(Thread.currentThread()) }
        })
        desk.manager.enable(); phone.manager.enable()
        try {
            phone.manager.pairWithOffer(desk.manager.startPairing())
            assertTrue(answered.get(4, java.util.concurrent.TimeUnit.SECONDS).name.startsWith("handoff-io"))
        } finally { desk.manager.disable(); phone.manager.disable() }
    }

    @Test fun connectWaitsForADialAlreadyUnderWay() {
        val net = FakeNet()
        val (desk, phone, _) = pairUp(net)
        try {
            waitFor("online") { desk.manager.isOnline(phone.identity.id) && phone.manager.isOnline(desk.identity.id) }
            // A listener that accepts and says nothing: the dial hangs in the handshake.
            java.net.ServerSocket(0).use { silent ->
                val ghost = Identity.create()
                val stored = PairedDevice(ghost.id, "Ghost", Pairing.toBase64Url(ghost.publicKey), 0, listOf("127.0.0.1"), silent.localPort)
                val lonely = TestDevice(net, "Lonely", initial = listOf(stored))
                lonely.manager.enable()
                val first = inThread { runCatching { lonely.manager.connect(ghost.id) } }
                waitFor("dialing") { lonely.manager.peers().single().state == PeerState.CONNECTING }
                val second = inThread { runCatching { lonely.manager.connect(ghost.id) } }
                Thread.sleep(200)
                assertFalse("must not report success while the first dial runs", second.isDone)
                silent.accept().close()
                assertTrue(first.get(8, java.util.concurrent.TimeUnit.SECONDS).isFailure)
                assertTrue(second.get(8, java.util.concurrent.TimeUnit.SECONDS).isFailure)
                lonely.manager.disable()
            }
        } finally { desk.manager.disable(); phone.manager.disable() }
    }

    @Test fun reconnectAttemptsGetFurtherApart() {
        val net = FakeNet()
        java.net.ServerSocket(0).use { refusing ->
            val times = java.util.Collections.synchronizedList(ArrayList<Long>())
            Thread {
                runCatching { while (true) { refusing.accept().close(); times += System.nanoTime() / 1_000_000 } }
            }.apply { isDaemon = true }.start()
            // The peer is announced and always hangs up; which side has the smaller id only changes the first delay.
            val ghost = Identity.create()
            val stored = PairedDevice(ghost.id, "Ghost", Pairing.toBase64Url(ghost.publicKey), 0, listOf("127.0.0.1"), refusing.localPort)
            val lonely = TestDevice(net, "Lonely", initial = listOf(stored), fallbackDialDelayMs = 20, reconnectBaseMs = 100)
            lonely.manager.enable()
            net.discovery(ghost.id).publish(ghost.id, refusing.localPort, pairing = false, callback = null)
            waitFor("four dials", 8000) { times.size >= 4 }
            lonely.manager.disable()
            val gaps = times.take(4).zipWithNext { a, b -> b - a }
            assertTrue("gaps $gaps", gaps[1] > gaps[0] * 1.4 && gaps[2] > gaps[1] * 1.4)
        }
    }
}

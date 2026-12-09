package com.voluene.monobrowser.handoff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/** In-memory "mDNS": every device sees the services published by the others. */
class FakeNet {
    private val published = HashMap<String, Triple<String, Int, Boolean>>()
    private class Watcher(val self: String, val up: (DiscoveredService) -> Unit, val down: (String) -> Unit)
    private val watchers = CopyOnWriteArrayList<Watcher>()

    fun discovery(self: String) = object : Discovery {
        override fun publish(id: String, port: Int, pairing: Boolean) {
            synchronized(published) { published[id] = Triple(id, port, pairing) }
            watchers.filter { it.self != id }.forEach { it.up(DiscoveredService(id, listOf("127.0.0.1"), port, pairing)) }
        }
        override fun browse(onUp: (DiscoveredService) -> Unit, onDown: (String) -> Unit): () -> Unit {
            val watcher = Watcher(self, onUp, onDown)
            watchers += watcher
            synchronized(published) { published.values.toList() }.filter { it.first != self }.forEach { onUp(DiscoveredService(it.first, listOf("127.0.0.1"), it.second, it.third)) }
            return { watchers -= watcher }
        }
        override fun stop() {
            synchronized(published) { published.remove(self) }
            watchers.filter { it.self != self }.forEach { it.down(self) }
        }
    }
}

class TestDevice(net: FakeNet, val name: String, platform: String = "desktop", initial: List<PairedDevice> = emptyList()) {
    val identity = Identity.create()
    @Volatile var saved: List<PairedDevice> = initial
    val received = CopyOnWriteArrayList<Message>()
    @Volatile var autoDecision: Boolean? = true
    val manager = HandoffManager(
        identity, platform, "test", { name }, initial, { saved = it }, net.discovery(identity.id), { listOf("127.0.0.1") },
        addressFilter = { true },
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
}

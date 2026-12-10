package com.voluene.monobrowser.handoff

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NoiseTest {
    private fun run(psk1: ByteArray? = null, psk2: ByteArray? = null): Triple<NoiseHandshake, NoiseHandshake, Pair<ByteArray, ByteArray>> {
        val si = HandoffCrypto.generatePrivateKey(); val sr = HandoffCrypto.generatePrivateKey()
        val prologue = Pairing.prologue(1)
        val init = NoiseHandshake(true, prologue, si, psk1)
        val resp = NoiseHandshake(false, prologue, sr, psk2)
        resp.readMessage(init.writeMessage("p1".toByteArray()))
        init.readMessage(resp.writeMessage("p2".toByteArray()))
        resp.readMessage(init.writeMessage("p3".toByteArray()))
        return Triple(init, resp, si to sr)
    }

    @Test fun bothSidesLearnStaticKeysAndShareTransportKeys() {
        val (init, resp, keys) = run()
        assertArrayEquals(HandoffCrypto.publicKey(keys.second), init.remoteStatic)
        assertArrayEquals(HandoffCrypto.publicKey(keys.first), resp.remoteStatic)
        val a = init.split(); val b = resp.split()
        assertArrayEquals(a.handshakeHash, b.handshakeHash)
        val ct = a.send.encryptWithAd(ByteArray(0), "hi".toByteArray())
        assertEquals("hi", b.receive.decryptWithAd(ByteArray(0), ct).decodeToString())
        val back = b.send.encryptWithAd(ByteArray(0), "yo".toByteArray())
        assertEquals("yo", a.receive.decryptWithAd(ByteArray(0), back).decodeToString())
    }

    @Test fun callbackTagVector() {
        // Same vector as the desktop test: HMAC-SHA256("monobrowser-pair-callback-v1", code)[0..8] in lowercase hex.
        assertEquals("8332f7143f30cf1a", Pairing.callbackTag("ABCDEFGHJKMN"))
        assertEquals(16, Pairing.callbackTag(Pairing.generateCode()).length)
    }

    @Test fun pskMismatchFailsInMessageThree() {
        val a = Pairing.pairPsk("ABCDEFGHJKMN"); val b = Pairing.pairPsk("ABCDEFGHJKMP")
        run(a, a)
        for ((x, y) in listOf(a to b, a to null)) {
            try { run(x, y); fail() } catch (_: HandshakeException) {}
        }
    }

    @Test fun prologueMismatchAndTamperingAreRejected() {
        val init = NoiseHandshake(true, Pairing.prologue(1), HandoffCrypto.generatePrivateKey())
        val resp = NoiseHandshake(false, Pairing.prologue(2), HandoffCrypto.generatePrivateKey())
        resp.readMessage(init.writeMessage())
        try { init.readMessage(resp.writeMessage()); fail() } catch (_: HandshakeException) {}
        val init2 = NoiseHandshake(true, Pairing.prologue(1), HandoffCrypto.generatePrivateKey())
        val resp2 = NoiseHandshake(false, Pairing.prologue(1), HandoffCrypto.generatePrivateKey())
        resp2.readMessage(init2.writeMessage())
        val m2 = resp2.writeMessage(); m2[40] = (m2[40].toInt() xor 1).toByte()
        try { init2.readMessage(m2); fail() } catch (_: HandshakeException) {}
    }

    @Test fun cipherStateRejectsTamperTruncationAndReplay() {
        val key = ByteArray(32) { 7 }
        val tx = CipherState(key); val rx = CipherState(key)
        val c0 = tx.encryptWithAd(ByteArray(0), "zero".toByteArray())
        val c1 = tx.encryptWithAd(ByteArray(0), "one".toByteArray())
        val bad = c0.copyOf(); bad[0] = (bad[0].toInt() xor 1).toByte()
        for (input in listOf(bad, c0.copyOf(5), c1)) { try { rx.decryptWithAd(ByteArray(0), input); fail() } catch (_: HandshakeException) {} }
        assertEquals("zero", rx.decryptWithAd(ByteArray(0), c0).decodeToString())
        assertEquals("one", rx.decryptWithAd(ByteArray(0), c1).decodeToString())
        try { rx.decryptWithAd(ByteArray(0), c0); fail() } catch (_: HandshakeException) {}
    }

    @Test fun lowOrderPointsAreRejected() {
        try { HandoffCrypto.dh(HandoffCrypto.generatePrivateKey(), ByteArray(32)); fail() } catch (_: Exception) {}
    }
}

class FramingTest {
    @Test fun framesSurviveArbitraryChunking() {
        val stream = Framing.encode("alpha".toByteArray(), 4) + Framing.encode("beta".toByteArray(), 4) + Framing.encode("g".toByteArray(), 4)
        for (step in listOf(1, 2, 3, 7, stream.size)) {
            val reader = FrameReader(4, 100)
            val got = mutableListOf<String>()
            var i = 0
            while (i < stream.size) {
                reader.push(stream.copyOfRange(i, minOf(stream.size, i + step)))
                while (true) { got += (reader.next() ?: break).decodeToString() }
                i += step
            }
            assertEquals(listOf("alpha", "beta", "g"), got)
        }
    }

    @Test fun oversizeAndZeroLengthFramesAreErrors() {
        val big = FrameReader(2, 10); big.push(byteArrayOf(0, 11))
        try { big.next(); fail() } catch (_: FrameException) {}
        val empty = FrameReader(2, 10); empty.push(byteArrayOf(0, 0))
        try { empty.next(); fail() } catch (_: FrameException) {}
    }

    @Test fun framingModeCanChangeBetweenFrames() {
        val reader = FrameReader(2, 100)
        reader.push(Framing.encode("hs".toByteArray(), 2) + Framing.encode("tr".toByteArray(), 4))
        assertEquals("hs", reader.next()!!.decodeToString())
        reader.switchTo(4, 100)
        assertEquals("tr", reader.next()!!.decodeToString())
    }
}

class PairingTest {
    @Test fun pairingUriRoundTripAndValidation() {
        val key = HandoffCrypto.publicKey(HandoffCrypto.generatePrivateKey())
        val offer = PairingOffer(Pairing.deviceId(key), "Phone", key, Pairing.generateCode(), 5000, listOf("192.168.0.2"))
        val parsed = PairingOffer.parse(offer.toUri())!!
        assertEquals(offer.id, parsed.id); assertEquals(offer.code, parsed.code); assertEquals(offer.addrs, parsed.addrs)
        assertNull(PairingOffer.parse(PairingOffer("0".repeat(32), "x", key, offer.code, 5000, emptyList()).toUri()))
        assertNull(PairingOffer.parse("https://example.com/"))
        assertNull(PairingOffer.parse(offer.toUri().replace("v=1", "v=2")))
        assertNull(PairingOffer.parse(offer.toUri().replace("p=5000", "p=70000")))
        assertNull(PairingOffer.parse(offer.toUri().replace(offer.code, "TOOSHORT")))
    }

    @Test fun codesAndAddresses() {
        val code = Pairing.generateCode()
        assertTrue(Regex("^[0-9A-HJKMNP-TV-Z]{12}$").matches(code))
        assertEquals(code, Pairing.normalizeCode(code.lowercase().chunked(4).joinToString(" ")))
        assertNull(Pairing.normalizeCode("ABC"))
        assertTrue(Pairing.isUsableAddress("192.168.1.5")); assertFalse(Pairing.isUsableAddress("127.0.0.1"))
        assertFalse(Pairing.isUsableAddress("fe80::1")); assertFalse(Pairing.isUsableAddress("not an ip")); assertTrue(Pairing.isUsableAddress("fd00::5"))
        assertEquals("a b c", Pairing.sanitizeName("  a\nb\u0000c  "))
        assertEquals(48, Pairing.sanitizeName("x".repeat(100)).length)
        assertTrue(Regex("^\\d{3} \\d{3}$").matches(Pairing.shortAuthString(HandoffCrypto.randomBytes(32))))
    }
}

class ProtocolTest {
    @Test fun roundTripOfEveryMessageType() {
        val stamp = Stamp(5, "a".repeat(32))
        val record = TabRecord("0000000000000001", "https://a.test/", "A", stamp, 1.5, stamp, false, stamp)
        val tab = HandoffTab("https://a.test/x", "T", "Main", PageScroll(0.5, "sec", 12.0),
            listOf(PageForm(0, "q", null, "text", "hello", null), PageForm(2, null, "agree", "checkbox", null, true)),
            listOf(PageMedia(0, "video", "https://a.test/v.mp4", 12.5, 100.0, true)))
        val messages = listOf(
            Message.Hello(1, "Phone", "android", "0.3.3", listOf("tabs")), Message.Ping(3), Message.Pong(3), Message.TabsGet("r1"),
            Message.Tabs("r1", listOf(TabSummary("7", "https://a.test/", "A", "Main", true))), Message.HandoffOffer("r2", tab),
            Message.HandoffResult("r2", "opened"), Message.HandoffPull("r3", "7"), Message.HandoffTabMsg("r3", tab), Message.HandoffTabMsg("r4", null),
            Message.PairConfirm(true), Message.CobrowseInvite("1".repeat(16), "Main"), Message.CobrowseAccept("1".repeat(16)),
            Message.CobrowseDecline("1".repeat(16)), Message.CobrowseStop("1".repeat(16)), Message.CobrowseSync("1".repeat(16), listOf(record)),
            Message.CobrowseFollow("1".repeat(16), true), Message.CobrowseView("1".repeat(16), "0000000000000001", 0.25),
        )
        for (message in messages) assertEquals(message.type, message, Protocol.parse(Protocol.encode(message)))
    }

    @Test fun hostileInputIsRejectedOrSanitized() {
        assertNull(Protocol.parse("not json"))
        assertNull(Protocol.parse("{\"t\":\"nope\"}"))
        assertNull(Protocol.parse("{\"t\":\"handoff.offer\",\"rid\":\"r\",\"tab\":{\"url\":\"javascript:alert(1)\",\"title\":\"x\"}}"))
        assertNull(Protocol.parse("{\"t\":\"handoff.offer\",\"rid\":\"r\",\"tab\":{\"url\":\"file:///etc/passwd\",\"title\":\"x\"}}"))
        assertNull(Protocol.parse("{\"t\":\"tabs.get\",\"rid\":\"../../x\"}"))
        val offer = Protocol.parse("{\"t\":\"handoff.offer\",\"rid\":\"r\",\"tab\":{\"url\":\"https://a.test/\",\"title\":\"a\\nb\",\"forms\":[{\"i\":0,\"type\":\"password\",\"value\":\"s\"},{\"i\":1,\"type\":\"text\",\"value\":\"ok\"}],\"scroll\":{\"fraction\":7}}}") as Message.HandoffOffer
        assertEquals("a b", offer.tab.title)
        assertEquals(listOf("text"), offer.tab.forms.map { it.type })
        assertEquals(1.0, offer.tab.scroll!!.fraction, 0.0)
        assertFalse(Protocol.isOpenableUrl("https://")); assertTrue(Protocol.isOpenableUrl("http://localhost:8080/a?b=c")); assertFalse(Protocol.isOpenableUrl("ftp://a.test/"))
    }

    @Test fun scriptsAreGeneratedForRestore() {
        val tab = HandoffTab("https://a.test/", "T", null, PageScroll(0.5, "x</script>", 3.0), listOf(PageForm(0, null, "q", "text", "</script>", null)))
        val js = HandoffScripts.restore(tab)
        assertFalse(js.contains("</script>"))
        assertTrue(js.contains("__mbHandoff"))
        assertFalse(js.contains("__DATA__"))
        assertTrue(HandoffScripts.scrollTo(0.4).contains("0.4 * max"))
        assertFalse(HandoffScripts.CAPTURE_NO_FORMS.contains("querySelectorAll('input"))
        assertTrue(HandoffScripts.CAPTURE_WITH_FORMS.contains("querySelectorAll('input"))
    }
}

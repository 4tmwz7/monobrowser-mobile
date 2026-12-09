package com.voluene.monobrowser.handoff

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Checks the Kotlin implementation against the same docs/handoff-test-vectors.json the desktop (TypeScript) tests use. */
class HandoffVectorsTest {
    private val vectors: JsonObject = Json.parseToJsonElement(
        javaClass.classLoader!!.getResourceAsStream("handoff-test-vectors.json")!!.readBytes().decodeToString(),
    ).jsonObject

    private fun JsonElement.s(): String = jsonPrimitive.content
    private fun JsonElement.hex(): ByteArray = s().hexToBytes()
    private fun JsonObject.str(key: String): String = getValue(key).s()
    private fun JsonObject.arr(key: String): JsonArray = getValue(key).jsonArray

    @Test fun rfc7748X25519() {
        val alice = "77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a".hexToBytes()
        assertEquals("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a", HandoffCrypto.publicKey(alice).toHex())
        val shared = HandoffCrypto.dh(alice, "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f".hexToBytes())
        assertEquals("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742", shared.toHex())
    }

    @Test fun primitives() {
        for (item in vectors.arr("x25519")) assertEquals(item.jsonObject.str("publicKey"), HandoffCrypto.publicKey(item.jsonObject.getValue("privateKey").hex()).toHex())
        for (item in vectors.arr("deviceIds")) assertEquals(item.jsonObject.str("id"), Pairing.deviceId(item.jsonObject.getValue("publicKey").hex()))
        for (item in vectors.arr("sha256")) assertEquals(item.jsonObject.str("output"), HandoffCrypto.sha256(item.jsonObject.str("input").toByteArray()).toHex())
        for (item in vectors.arr("frames")) {
            val o = item.jsonObject
            assertEquals(o.str("frame"), Framing.encode(o.getValue("body").hex(), o.getValue("prefix").jsonPrimitive.content.toInt()).toHex())
        }
    }

    @Test fun pairing() {
        val p = vectors.getValue("pairing").jsonObject
        for (item in p.arr("codes")) {
            val o = item.jsonObject
            val expected = o.getValue("normalized").let { if (it is JsonNull) null else it.s() }
            assertEquals(expected, Pairing.normalizeCode(o.str("input")))
        }
        for (item in p.arr("psk")) assertEquals(item.jsonObject.str("psk"), Pairing.pairPsk(item.jsonObject.str("code")).toHex())
        for (item in p.arr("formatted")) assertEquals(item.jsonObject.str("text"), Pairing.formatCode(item.jsonObject.str("code")))
        for (item in p.arr("uri")) {
            val o = item.jsonObject
            val offer = PairingOffer(o.str("id"), o.str("name"), o.getValue("key").hex(), o.str("code"), o.getValue("port").jsonPrimitive.content.toInt(), o.arr("addrs").map { it.s() })
            assertEquals(o.str("uri"), offer.toUri())
            val parsed = PairingOffer.parse(o.str("uri"))!!
            assertEquals(offer.id, parsed.id)
            assertEquals(offer.name, parsed.name)
            assertArrayEquals(offer.key, parsed.key)
            assertEquals(offer.code, parsed.code)
            assertEquals(offer.port, parsed.port)
            assertEquals(offer.addrs, parsed.addrs)
        }
    }

    @Test fun noiseHandshakeVectorsReproduceByteForByte() {
        for (item in vectors.arr("noise")) {
            val o = item.jsonObject
            val psk = o.getValue("psk").let { if (it is JsonNull) null else it.hex() }
            val prologue = Pairing.prologue(o.getValue("mode").jsonPrimitive.content.toInt())
            assertEquals(o.str("prologue"), prologue.toHex())
            val init = NoiseHandshake(true, prologue, o.getValue("initiatorStatic").hex(), psk, o.getValue("initiatorEphemeral").hex())
            val resp = NoiseHandshake(false, prologue, o.getValue("responderStatic").hex(), psk, o.getValue("responderEphemeral").hex())
            val m1 = init.writeMessage(); resp.readMessage(m1)
            val m2 = resp.writeMessage(); init.readMessage(m2)
            val m3 = init.writeMessage(); resp.readMessage(m3)
            assertEquals(o.str("name"), o.arr("messages").map { it.s() }, listOf(m1, m2, m3).map { it.toHex() })
            val a = init.split(); val b = resp.split()
            assertEquals(o.str("handshakeHash"), a.handshakeHash.toHex())
            assertEquals(o.str("sas"), Pairing.shortAuthString(a.handshakeHash))
            val t = o.getValue("transport").jsonObject
            t.arr("plaintexts").forEachIndexed { index, plain ->
                val bytes = plain.s().toByteArray()
                val c1 = a.send.encryptWithAd(ByteArray(0), bytes)
                assertEquals(t.arr("initiatorToResponder")[index].s(), c1.toHex())
                assertArrayEquals(bytes, b.receive.decryptWithAd(ByteArray(0), c1))
                val c2 = b.send.encryptWithAd(ByteArray(0), bytes)
                assertEquals(t.arr("responderToInitiator")[index].s(), c2.toHex())
                assertArrayEquals(bytes, a.receive.decryptWithAd(ByteArray(0), c2))
            }
        }
    }

    private fun record(e: JsonElement): TabRecord = Protocol.parseTabRecord(e) ?: error("bad record $e")

    @Test fun cobrowseMergeVectors() {
        val device = "a".repeat(32)
        for (item in vectors.arr("cobrowseMerge")) {
            val o = item.jsonObject
            val name = o.str("name")
            val state = CobrowseState(device, { 0 })
            state.applyRemote(o.arr("local").map(::record))
            val changes = state.applyRemote(o.arr("remote").map(::record)).map { it.label() }
            assertEquals(name, o.arr("changes").map { it.s() }, changes)
            assertEquals(name, o.arr("result").map(::record), state.snapshot().sortedBy { it.gid })
            assertEquals(name, o.arr("order").map { it.s() }, state.ordered().map { it.gid })
        }
    }

    @Test fun cobrowseLocalOperationVectors() {
        val local = vectors.getValue("cobrowseLocal").jsonObject
        var clock = 1000L
        val state = CobrowseState(local.str("device"), { clock })
        val times = listOf(1000L, 1001L, 1001L, 1002L, 1003L, 1004L)
        val steps: List<() -> List<TabRecord?>> = listOf(
            { listOf(state.localOpen("https://a.test/", "A", "0000000000000001")) },
            { listOf(state.localOpen("https://b.test/", "B", "0000000000000002")) },
            { listOf(state.localOpen("https://c.test/", "C", "0000000000000003")) },
            { listOf(state.localNavigate("0000000000000001", "https://a.test/x", "AX")) },
            { state.localMove("0000000000000003", 0) },
            { listOf(state.localClose("0000000000000002")) },
        )
        steps.forEachIndexed { index, step ->
            clock = times[index]
            val expected = local.arr("steps")[index].jsonObject.arr("records").map(::record)
            assertEquals("step $index", expected, step())
        }
        assertEquals(local.arr("order").map { it.s() }, state.ordered().map { it.gid })
    }
}

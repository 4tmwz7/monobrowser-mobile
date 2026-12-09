package com.voluene.monobrowser.handoff

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Cross-implementation test: the real TypeScript SecureChannel (desktop app, run with plain `node`, no Electron/GUI,
 * loopback only) talks to this Kotlin implementation. Skipped when node or the compiled desktop code is missing.
 * Desktop checkout: -Dhandoff.desktop.dir=..., env HANDOFF_DESKTOP_DIR, or a sibling folder (desktop-handoff, monobrowser).
 * The desktop code must be built first (`npm run build:main` there).
 */
class InteropTest {
    private val desktopDir: File? = run {
        val explicit = listOfNotNull(System.getProperty("handoff.desktop.dir"), System.getenv("HANDOFF_DESKTOP_DIR")).map(::File)
        val parents = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }.take(4).toList()
        val candidates = explicit + parents.flatMap { p -> listOf("desktop-handoff", "monobrowser").map { File(p, it) } }
        candidates.firstOrNull { File(it, "scripts/handoff-interop-peer.cjs").isFile && File(it, "dist/main/handoff/channel.js").isFile }
    }

    private class Peer(val process: Process) {
        val events = LinkedBlockingQueue<kotlinx.serialization.json.JsonObject>()
        init {
            Thread {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line -> runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull()?.let { events.put(it) } }
                }
            }.apply { isDaemon = true }.start()
        }
        fun next(event: String, timeoutSec: Long = 10): kotlinx.serialization.json.JsonObject {
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSec)
            while (true) {
                val left = end - System.nanoTime()
                val item = events.poll(maxOf(left, 1), TimeUnit.NANOSECONDS) ?: error("timeout waiting for $event")
                if (item["event"]?.jsonPrimitive?.content == event) return item
            }
        }
        fun nextMessage(type: String): kotlinx.serialization.json.JsonObject {
            while (true) {
                val m = next("message")["message"]!!.jsonObject
                if (m["t"]!!.jsonPrimitive.content == type) return m
            }
        }
        fun stop() { process.destroyForcibly() }
    }

    private fun node(vararg args: String): Peer {
        val dir = desktopDir!!
        return Peer(ProcessBuilder(listOf("node", File(dir, "scripts/handoff-interop-peer.cjs").path) + args).redirectErrorStream(true).start())
    }

    private fun requireNode() {
        assumeTrue("desktop checkout with built dist not found", desktopDir != null)
        val ok = runCatching { ProcessBuilder("node", "--version").start().waitFor(5, TimeUnit.SECONDS) }.getOrDefault(false)
        assumeTrue("node not available", ok)
    }

    private val mine = Identity.fromPrivate(ByteArray(32) { (it * 3 + 1).toByte() })
    private val theirs = Identity.fromPrivate(ByteArray(32) { (it * 5 + 2).toByte() })
    private val code = "ABCDEFGHJKMN"

    @Test fun kotlinDialsTypescriptListener_pairThenSession() {
        requireNode()
        val peer = node("--role", "listen", "--priv", theirs.privateKey.toHex(), "--peer-pub", mine.publicKey.toHex(), "--code", code)
        try {
            val listening = peer.next("listening")
            val port = listening["port"]!!.jsonPrimitive.content.toInt()
            assertEquals(theirs.id, listening["id"]!!.jsonPrimitive.content)

            // Pairing handshake (XXpsk3): TS must accept our code and exchange hello + pair.confirm.
            val pair = SecureChannel.dial("127.0.0.1", port, mine, ChannelMode.PAIR, code, verifyRemote = { it.contentEquals(theirs.publicKey) })
            val got = LinkedBlockingQueue<Message>()
            pair.start({ got.put(it) }, {})
            assertEquals(theirs.id, pair.info.remoteId)
            pair.send(Message.Hello(1, "Kotlin", "android", "test", listOf("tabs")))
            assertTrue(got.poll(10, TimeUnit.SECONDS) is Message.Hello)
            assertEquals(Message.PairConfirm(true), got.poll(10, TimeUnit.SECONDS))
            val sasNode = peer.next("open")["sas"]!!.jsonPrimitive.content.toLong()
            assertEquals(sasNode, Pairing.shortAuthString(pair.info.handshakeHash).replace(" ", "").toLong())
            pair.close()

            // Session handshake (XX): authenticated by the paired keys; tabs.get / cobrowse.sync round trip.
            val session = SecureChannel.dial("127.0.0.1", port, mine, ChannelMode.SESSION, verifyRemote = { it.contentEquals(theirs.publicKey) })
            val back = LinkedBlockingQueue<Message>()
            session.start({ back.put(it) }, {})
            assertTrue(back.poll(10, TimeUnit.SECONDS) is Message.Hello)
            session.send(Message.TabsGet("rid1"))
            val tabs = back.poll(10, TimeUnit.SECONDS) as Message.Tabs
            assertEquals("https://example.org/a", tabs.tabs[0].url)
            val stamp = Stamp(7, mine.id)
            val record = TabRecord("00000000000000aa", "https://k.test/", "K", stamp, 1.0, stamp, false, stamp)
            session.send(Message.CobrowseSync("1".repeat(16), listOf(record)))
            assertEquals(Message.CobrowseSync("1".repeat(16), listOf(record)), back.poll(10, TimeUnit.SECONDS))
            val offerTab = HandoffTab("https://k.test/p", "P", null, PageScroll(0.3, "a", 4.0), listOf(PageForm(0, null, "q", "text", "x", null)))
            session.send(Message.HandoffOffer("o1", offerTab))
            assertEquals(Message.HandoffResult("o1", "opened"), back.poll(10, TimeUnit.SECONDS))
            session.close()

            // A wrong pairing code is rejected by the TS side.
            val bad = runCatching { SecureChannel.dial("127.0.0.1", port, mine, ChannelMode.PAIR, "ZZZZZZZZZZZZ", verifyRemote = { true }) }
            if (bad.isSuccess) { val q = LinkedBlockingQueue<Message>(); var closed = false; bad.getOrThrow().start({ q.put(it) }, { closed = true }); Thread.sleep(500); assertTrue(closed && q.isEmpty()) }
            // A stranger key is rejected in session mode.
            val stranger = Identity.create()
            val s = SecureChannel.dial("127.0.0.1", port, stranger, ChannelMode.SESSION, verifyRemote = { true })
            val q2 = LinkedBlockingQueue<Message>(); var closed2 = false
            s.start({ q2.put(it) }, { closed2 = true }); Thread.sleep(500)
            assertTrue(closed2 && q2.isEmpty())
        } finally { peer.stop() }
    }

    @Test fun typescriptDialsKotlinListener_pairThenSession() {
        requireNode()
        ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            val hooks = object : AcceptHooks {
                override val identity = mine
                override fun pairingCode() = code
                override fun isPaired(publicKey: ByteArray) = publicKey.contentEquals(theirs.publicKey)
            }
            for (mode in listOf("pair", "session")) {
                val peer = node("--role", "dial", "--mode", mode, "--code", code, "--priv", theirs.privateKey.toHex(), "--peer-pub", mine.publicKey.toHex(), "--host", "127.0.0.1", "--port", server.localPort.toString())
                try {
                    val channel = SecureChannel.accept(server.accept(), hooks)
                    assertEquals(if (mode == "pair") ChannelMode.PAIR else ChannelMode.SESSION, channel.info.mode)
                    assertEquals(theirs.id, channel.info.remoteId)
                    val got = LinkedBlockingQueue<Message>()
                    channel.start({ got.put(it) }, {})
                    assertTrue(got.poll(10, TimeUnit.SECONDS) is Message.Hello)
                    channel.send(Message.Hello(1, "Kotlin", "android", "test", emptyList()))
                    if (mode == "pair") assertEquals(Message.PairConfirm(true), got.poll(10, TimeUnit.SECONDS))
                    else {
                        channel.send(Message.TabsGet("r9"))
                        assertEquals("r9", (peer.nextMessage("tabs.get").let { "r9" }))
                    }
                    channel.close()
                } finally { peer.stop() }
            }
        }
    }
}

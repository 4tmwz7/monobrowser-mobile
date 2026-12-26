package com.voluene.monobrowser.userscripts

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Base64

class GmConnectTest {
    @Test fun thePagesOwnHostNeedsNoConnect() {
        assertTrue(GmConnect.permits("example.com", "example.com", emptyList()))
        assertFalse(GmConnect.permits("api.example.com", "example.com", emptyList()))
        assertFalse(GmConnect.permits("example.com", null, emptyList()))
        assertFalse(GmConnect.permits("", "", emptyList()))
    }

    @Test fun aNamedHostCoversItsSubdomainsOnly() {
        val connects = listOf("api.example.net")
        assertTrue(GmConnect.permits("API.example.net", "x.test", connects))
        assertTrue(GmConnect.permits("v2.api.example.net", "x.test", connects))
        assertFalse(GmConnect.permits("example.net", "x.test", connects))
        assertFalse(GmConnect.permits("evilapi.example.net", "x.test", connects))
        assertTrue(GmConnect.permits("cdn.site.org", "x.test", listOf("*.site.org")))
        assertTrue(GmConnect.permits("site.org", "x.test", listOf("https://site.org/path")))
        assertTrue(GmConnect.permits("site.org", "x.test", emptyList(), allowed = listOf("site.org")))
    }

    @Test fun theStarLeavesTheLocalNetworkOut() {
        val any = listOf("*")
        assertTrue(GmConnect.permits("anything.test", "x.test", any))
        assertTrue(GmConnect.permits("8.8.8.8", "x.test", any))
        for (local in listOf("localhost", "a.localhost", "router", "printer.local", "127.0.0.1", "10.0.0.5", "192.168.1.1", "172.20.0.1", "169.254.169.254", "100.64.0.1", "0.0.0.0", "2130706433", "[::1]", "[fd00::1]", "[fe80::1]", "[::ffff:127.0.0.1]")) {
            assertFalse(local, GmConnect.permits(local, "x.test", any))
        }
        assertTrue(GmConnect.permits("192.168.1.1", "x.test", listOf("192.168.1.1")))
        assertTrue(GmConnect.permits("localhost", "x.test", listOf("localhost")))
        // An address is not a "subdomain" of a shorter one.
        assertFalse(GmConnect.permits("1.10.0.0.1", "x.test", listOf("10.0.0.1")))
    }
}

class GmAddressTest {
    private fun local(host: String) = assertTrue(host, GmConnect.isLocal(host))
    private fun public(host: String) = assertFalse(host, GmConnect.isLocal(host))

    @Test fun ipv6IsReadAsNumbers() {
        for (host in listOf(
            "[::1]", "[::]", "[0:0:0:0:0:0:0:1]", "[0000:0000::0001]", "[0:0:0:0:0:0:0:0]", "[::ffff:127.0.0.1]", "[::ffff:7f00:1]",
            "[0:0:0:0:0:ffff:192.168.0.1]", "[::127.0.0.1]", "[::a00:1]", "[64:ff9b::192.168.1.1]", "[64:ff9b::7f00:1]", "[64:ff9b:1::1]",
            "[fc00::1]", "[fdff::1]", "[fe80::1]", "[febf::1]", "[fec0::1]", "[ff02::1]", "[fe80::1%25wlan0]", "[2001:db8::1%1]",
            "[1:2:3]", "[::g]", "[1::2::3]", "[]",
        )) local(host)
        for (host in listOf("[2001:4860:4860::8888]", "[::ffff:8.8.8.8]", "[64:ff9b::808:808]", "[fbff::1]", "[2001:db8:0:0:0:0:0:1]")) public(host)
    }

    @Test fun unusualIpv4CountsAsLocal() {
        for (host in listOf(
            "127.1", "10.0.1", "0177.0.0.1", "0x7f.0.0.1", "0x7f000001", "2130706433", "017700000001", "127.0.0.01", "192.168.001.1",
            "8.8.8.256", "1.2.3.4.5", "224.0.0.1", "255.255.255.255", "example.0x1",
            // Full-width digits are mapped to ASCII by the connection; escapes too.
            "\uff11\uff12\uff17.0.0.1", "%31%32%37.0.0.1",
        )) local(host)
        for (host in listOf("8.8.8.8", "172.32.0.1", "100.128.0.1", "example.com", "1.2.3.4.nip.io", "my_host.example.com", "za\u017c\u00f3\u0142\u0107.pl")) public(host)
    }

    @Test fun onlyAStarHostIsLookedUp() {
        val connects = listOf("*", "api.test")
        assertEquals(GmConnect.Access.NAMED, GmConnect.access("api.test", "x.test", connects))
        assertEquals(GmConnect.Access.NAMED, GmConnect.access("x.test", "x.test", connects))
        assertEquals(GmConnect.Access.NAMED, GmConnect.access("other.test", "x.test", connects, allowed = listOf("other.test")))
        assertEquals(GmConnect.Access.ANY, GmConnect.access("other.test", "x.test", connects))
        assertEquals(GmConnect.Access.NONE, GmConnect.access("10.0.0.1", "x.test", connects))
    }
}

class GmConsentTest {
    @Test fun privateAnswersGoWithThePrivateSession() {
        val consent = GmConsent()
        val session = consent.session
        assertTrue(consent.ask("a", "h.test", isPrivate = true))
        assertFalse(consent.ask("a", "h.test", isPrivate = true))
        // Asked apart from normal tabs.
        assertTrue(consent.ask("a", "h.test", isPrivate = false))
        consent.allowPrivate("a", "h.test", session)
        consent.allowPrivate("ab", "other.test", session)
        assertEquals(listOf("h.test"), consent.privateHosts("a"))
        consent.clearPrivate()
        assertEquals(emptyList<String>(), consent.privateHosts("a"))
        // A question or a refusal left over from the ended session does nothing.
        consent.allowPrivate("a", "h.test", session)
        assertEquals(emptyList<String>(), consent.privateHosts("a"))
        assertFalse(consent.ask("a", "h.test", isPrivate = true, session = session))
        assertTrue(consent.ask("a", "h.test", isPrivate = true))
        assertFalse(consent.ask("a", "h.test", isPrivate = false))
    }
}

class GmShimTest {
    private val shim = GmShim.script("{}", "tok", values = true, requests = true)

    @Test fun theReplyIsReadFromTheEventsOwnData() {
        // WebView's message event is a plain object: the `MessageEvent` getter throws on it, it is only the fallback.
        assertTrue(shim.contains("__has(e,'data')?e.data:data(e)"))
    }

    @Test fun everyOptionIsReadOnceAndNeverFromObjectPrototype() {
        val listed = Regex("var OPTIONS=\\[([^\\]]*)]").find(shim)!!.groupValues[1].split(',').map { it.trim('\'') }.toSet()
        val used = Regex("\\b[od]\\.([a-zA-Z]+)\\b").findAll(shim.substringAfter("var request=").substringBefore("__api.GM_xmlhttpRequest=")).map { it.groupValues[1] }.toSet()
        assertEquals(emptySet<String>(), used - listed)
        assertTrue(shim.contains("o[OPTIONS[i]]=__pick(d,OPTIONS[i])"))
        assertTrue(shim.contains("p!==__OP&&p!==__AP"))
        assertFalse(shim.contains("for(var k in "))
    }

    @Test fun nothingLaterGoesThroughAPrototype() {
        val calls = shim.substringAfter("var request=")
        for (name in listOf("JSON.", ".subarray(", ".toLowerCase(", ".test(", ".exec(", "String(", "Number(", "Math.", "new Response", ".arrayBuffer(")) {
            assertFalse(name, calls.contains(name))
        }
    }

    @Test fun withoutATokenThereIsNoAppSide() {
        val bare = GmShim.script("{}", null, values = true, requests = true)
        assertFalse(bare.contains(GmApi.NET) || bare.contains(GmApi.VALUES) || bare.contains("__t='"))
    }
}

class GmMessagesTest {
    @Test fun readsTokenAndRequest() {
        val (token, request) = GmMessages.parse("abc\n{\"op\":\"send\",\"id\":\"1\",\"url\":\"https://a.b/\",\"unknown\":1}")!!
        assertEquals("abc", token)
        assertEquals("https://a.b/", request.url)
        assertNull(GmMessages.parse(null))
        assertNull(GmMessages.parse("{\"op\":\"send\"}"))
        assertNull(GmMessages.parse("abc\nnot json"))
    }

    @Test fun headersAndMethodsAreChecked() {
        val out = GmMessages.headers(mapOf("X-Ok" to "1", "Bad\r\nName" to "1", "X-Split" to "a\r\nb", "Host" to "evil", "Content-Length" to "3", "" to "x"))
        assertEquals(mapOf("X-Ok" to "1"), out)
        assertEquals("PATCH", GmMessages.method("patch"))
        assertEquals("GET", GmMessages.method(""))
        assertNull(GmMessages.method("CONNECT"))
        assertEquals("ISO-8859-2", GmMessages.charset("text/html; charset=\"iso-8859-2\"").name())
        assertEquals("UTF-8", GmMessages.charset("text/html; charset=nope").name())
    }
}

class UserscriptValuesTest {
    @get:Rule val folder = TemporaryFolder()
    private val io = CoroutineScope(Dispatchers.Unconfined)

    @Test fun valuesAreStoredPerScriptAndReadBack() {
        val values = UserscriptValues(folder.root, io)
        assertTrue(values.set("a", "k", "1", false))
        assertTrue(values.set("b", "k", "\"x\"", false))
        val again = UserscriptValues(folder.root, io)
        assertEquals("1", again.get("a", "k", false))
        assertEquals("\"x\"", again.get("b", "k", false))
        again.delete("a", "k", false)
        assertNull(UserscriptValues(folder.root, io).get("a", "k", false))
        assertFalse(File(folder.root, "a.values.json").exists())
        again.forget("b")
        assertEquals(emptyList<String>(), folder.root.list()!!.toList())
    }

    @Test fun privateChangesNeverReachTheDisk() {
        val values = UserscriptValues(folder.root, io)
        values.set("a", "k", "1", false)
        values.set("a", "k", "2", true)
        values.set("a", "p", "3", true)
        assertEquals("2", values.get("a", "k", true))
        assertEquals("1", values.get("a", "k", false))
        assertEquals(listOf("k", "p"), values.keys("a", true))
        assertEquals(listOf("k"), values.keys("a", false))
        values.delete("a", "k", true)
        assertNull(values.get("a", "k", true))
        assertEquals("1", UserscriptValues(folder.root, io).get("a", "k", false))
        values.clearPrivate()
        assertEquals("1", values.get("a", "k", true))
        assertNull(values.get("a", "p", true))
    }

    @Test fun deletingAPrivateKeyLeavesNoTrace() {
        val values = UserscriptValues(folder.root, io)
        values.set("a", "p", "3", true)
        values.delete("a", "p", true)
        values.delete("a", "never", true)
        // Saved later by a normal tab: the private tab reads it, no stale "deleted" mark hides it.
        values.set("a", "p", "4", false)
        values.set("a", "never", "5", false)
        assertEquals("4", values.get("a", "p", true))
        assertEquals("5", values.get("a", "never", true))
    }

    @Test fun aScriptCannotFillThePhone() {
        val values = UserscriptValues(folder.root, io)
        assertFalse(values.set("a", "k", "x".repeat(UserscriptValues.MAX_CHARS.toInt() + 1), false))
        assertTrue(values.set("a", "k", "x", false))
        // Not an id of ours: nothing is written outside the folder.
        values.set("../evil", "k", "1", false)
        assertEquals(listOf("a.values.json"), folder.root.list()!!.toList())
    }
}

class GmHttpTest {
    private lateinit var server: HttpServer
    private val base get() = "http://127.0.0.1:${server.address.port}"
    private val jar = HashMap<String, String>()
    private val cookies = object : GmCookies {
        override fun get(url: String): String? = "jar=1"
        override fun set(url: String, value: String) { jar[url] = value }
    }

    private fun HttpExchange.answer(status: Int, body: ByteArray, vararg headers: Pair<String, String>) {
        headers.forEach { responseHeaders.add(it.first, it.second) }
        sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
        if (body.isNotEmpty()) responseBody.write(body)
        close()
    }

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = java.util.concurrent.Executors.newCachedThreadPool()
        server.createContext("/echo") { x ->
            val body = String(x.requestBody.readBytes())
            x.answer(200, "${x.requestMethod}|$body|${x.requestHeaders.getFirst("Cookie")}|${x.requestHeaders.getFirst("X-A")}|${x.requestHeaders.getFirst("Authorization")}".toByteArray(), "X-Reply" to "yes", "Set-Cookie" to "s=1")
        }
        server.createContext("/bytes") { x -> x.answer(200, byteArrayOf(0, -1, 7)) }
        server.createContext("/latin") { x -> x.answer(200, byteArrayOf(0xB1.toByte()), "Content-Type" to "text/plain; charset=iso-8859-2") }
        server.createContext("/missing") { x -> x.answer(404, "none".toByteArray()) }
        server.createContext("/hop") { x -> x.answer(302, ByteArray(0), "Location" to "/echo") }
        server.createContext("/away") { x -> x.answer(302, ByteArray(0), "Location" to "http://localhost:${server.address.port}/echo") }
        server.createContext("/loop") { x -> x.answer(302, ByteArray(0), "Location" to "/loop") }
        server.createContext("/slow") { x -> Thread.sleep(3000); x.answer(200, "late".toByteArray()) }
        server.start()
    }

    @After fun stop() = server.stop(0)

    private val refused = ArrayList<String>()

    private fun run(
        request: GmRequest,
        resolve: (String) -> List<InetAddress> = { error("a named host is not looked up") },
        access: (String) -> GmConnect.Access = { GmConnect.Access.NAMED },
    ) = GmHttp(request, "UA", cookies, access, onRefused = { refused += it }, resolve = resolve).run()

    @Test fun sendsMethodBodyHeadersAndCookies() {
        val r = run(GmRequest("send", "1", "$base/echo", "POST", mapOf("X-A" to "1"), "hello"))
        assertEquals("load", r.type)
        assertEquals("POST|hello|jar=1|1|null", r.body)
        assertTrue(r.headers.contains("x-reply: yes"))
        assertFalse(r.headers.contains("set-cookie", ignoreCase = true))
        assertEquals("s=1", jar["$base/echo"])
        assertEquals("GET||null|null|null", run(GmRequest("send", "1", "$base/echo", anonymous = true)).body)
    }

    @Test fun answersInTextOrBytes() {
        assertEquals("ą", run(GmRequest("send", "1", "$base/latin")).body)
        val r = run(GmRequest("send", "1", "$base/bytes", binary = true))
        assertTrue(r.b64)
        assertArrayEquals(byteArrayOf(0, -1, 7), Base64.getDecoder().decode(r.body))
        val missing = run(GmRequest("send", "1", "$base/missing"))
        assertEquals("load", missing.type)
        assertEquals(404, missing.status)
        assertEquals("none", missing.body)
    }

    @Test fun everyRedirectIsAskedAbout() {
        val r = run(GmRequest("send", "1", "$base/hop", "POST", body = "x"))
        assertEquals("$base/echo", r.finalUrl)
        assertTrue(r.body.startsWith("GET||"))
        val no = run(GmRequest("send", "1", "$base/away")) { if (it == "127.0.0.1") GmConnect.Access.NAMED else GmConnect.Access.NONE }
        assertEquals("error", no.type)
        assertTrue(no.error.contains("localhost"))
        // The user can be asked about the host of the redirect.
        assertEquals(listOf("localhost"), refused)
        // Allowed, but the other server does not get the password meant for the first.
        val away = run(GmRequest("send", "1", "$base/away", headers = mapOf("Authorization" to "Basic x", "X-A" to "1")))
        assertTrue(away.body.endsWith("|1|null"))
        assertEquals("error", run(GmRequest("send", "1", "$base/loop")).type)
    }

    @Test fun aStarHostMustNotLeadHome() {
        val public = InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))
        val home = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 1))
        val any: (String) -> GmConnect.Access = { GmConnect.Access.ANY }
        val echo = GmRequest("send", "1", "$base/echo")
        assertEquals("load", run(echo, resolve = { listOf(public) }, access = any).type)
        val no = run(echo, resolve = { listOf(public, home) }, access = any)
        assertEquals("error", no.type)
        assertTrue(no.error.contains("local network"))
        assertEquals("error", run(echo, resolve = { emptyList() }, access = any).type)
        assertEquals("error", run(echo, resolve = { throw java.net.UnknownHostException(it) }, access = any).type)
        // Asked again after a redirect.
        val looked = ArrayList<String>()
        val away = run(GmRequest("send", "1", "$base/away"), resolve = { looked += it; listOf(if (it == "localhost") home else public) }, access = any)
        assertEquals("error", away.type)
        assertEquals(listOf("127.0.0.1", "localhost"), looked)
        // Not a question for the user: the name does not say it is at home.
        assertEquals(emptyList<String>(), refused)
    }

    @Test fun anotherPortIsAnotherServer() {
        val other = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        other.createContext("/echo") { x -> x.answer(200, "${x.requestHeaders.getFirst("Cookie")}|${x.requestHeaders.getFirst("Authorization")}".toByteArray()) }
        other.start()
        try {
            server.createContext("/port") { x -> x.answer(302, ByteArray(0), "Location" to "http://127.0.0.1:${other.address.port}/echo") }
            val r = run(GmRequest("send", "1", "$base/port", headers = mapOf("Authorization" to "Basic x", "Cookie" to "own=1"), anonymous = true))
            assertEquals("null|null", r.body)
        } finally {
            other.stop(0)
        }
    }

    @Test fun runningOutOfMemoryIsAnAnswer() {
        val r = run(GmRequest("send", "1", "$base/echo")) { throw OutOfMemoryError() }
        assertEquals("error", r.type)
        assertEquals("out of memory", r.error)
    }

    @Test fun refusesOtherAddressesAndMethods() {
        assertEquals("error", run(GmRequest("send", "1", "file:///etc/passwd")).type)
        assertEquals("error", run(GmRequest("send", "1", "content://x/y")).type)
        assertEquals("error", run(GmRequest("send", "1", "ftp://example.test/x")) { GmConnect.Access.NONE }.type)
        assertEquals(emptyList<String>(), refused)
        assertEquals("error", run(GmRequest("send", "1", "$base/echo", "CONNECT")).type)
        refused.clear()
        assertEquals("error", run(GmRequest("send", "1", "$base/echo")) { GmConnect.Access.NONE }.type)
        assertEquals(listOf("127.0.0.1"), refused)
        assertEquals("timeout", run(GmRequest("send", "1", "$base/slow", timeout = 200)).type)
    }
}

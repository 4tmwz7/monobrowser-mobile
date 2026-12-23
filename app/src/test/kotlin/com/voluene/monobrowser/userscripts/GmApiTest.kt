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

    private fun run(request: GmRequest, permitted: (String) -> Boolean = { true }) = GmHttp(request, "UA", cookies, permitted).run()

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
        val refused = run(GmRequest("send", "1", "$base/away")) { it == "127.0.0.1" }
        assertEquals("error", refused.type)
        assertTrue(refused.error.contains("localhost"))
        // Allowed, but the other server does not get the password meant for the first.
        val away = run(GmRequest("send", "1", "$base/away", headers = mapOf("Authorization" to "Basic x", "X-A" to "1")))
        assertTrue(away.body.endsWith("|1|null"))
        assertEquals("error", run(GmRequest("send", "1", "$base/loop")).type)
    }

    @Test fun refusesOtherAddressesAndMethods() {
        assertEquals("error", run(GmRequest("send", "1", "file:///etc/passwd")).type)
        assertEquals("error", run(GmRequest("send", "1", "content://x/y")).type)
        assertEquals("error", run(GmRequest("send", "1", "$base/echo", "CONNECT")).type)
        assertEquals("error", run(GmRequest("send", "1", "$base/echo")) { false }.type)
        assertEquals("timeout", run(GmRequest("send", "1", "$base/slow", timeout = 200)).type)
    }
}

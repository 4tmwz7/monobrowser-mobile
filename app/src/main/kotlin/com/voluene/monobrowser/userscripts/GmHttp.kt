package com.voluene.monobrowser.userscripts

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Base64

/** Cookies of the tab's profile, as the requests of its scripts use them. */
interface GmCookies {
    fun get(url: String): String?
    fun set(url: String, value: String)
}

/**
 * One `GM_xmlhttpRequest`: a plain HTTP request made by the app, so the page's same-origin rules do not apply to it. Only
 * http(s), only to hosts [access] lets through - asked again for every redirect - and with a size limit. A host that only
 * `@connect *` covers is looked up first and refused when one of its addresses is local. Blocking.
 */
class GmHttp(
    private val request: GmRequest,
    private val userAgent: String?,
    private val cookies: GmCookies?,
    private val access: (host: String) -> GmConnect.Access,
    private val onProgress: (GmReply) -> Unit = {},
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    /** No rule covers this host (of the request or of a redirect). */
    private val onRefused: (host: String) -> Unit = {},
    private val resolve: (host: String) -> List<InetAddress> = { host ->
        // The connection looks up the ASCII form of an international name.
        InetAddress.getAllByName(if (host.all { it.code < 128 }) host else java.net.IDN.toASCII(host)).toList()
    },
) {
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile var aborted = false
        private set

    /** From any thread. */
    fun abort() {
        aborted = true
        runCatching { connection?.disconnect() }
    }

    fun run(): GmReply = try {
        perform()
    } catch (_: SocketTimeoutException) {
        GmReply(request.id, "timeout")
    } catch (e: Exception) {
        GmReply(request.id, "error", error = e.message ?: e.javaClass.simpleName)
    } catch (_: OutOfMemoryError) {
        GmReply(request.id, "error", error = "out of memory")
    }

    private fun perform(): GmReply {
        fun fail(text: String) = GmReply(request.id, "error", error = text)
        var method = GmMessages.method(request.method) ?: return fail("method not allowed: ${request.method}")
        var body = request.body?.let { if (request.b64) Base64.getDecoder().decode(it) else it.toByteArray() }?.takeIf { method != "GET" && method != "HEAD" }
        var headers = GmMessages.headers(request.headers)
        var url = URL(request.url)
        val deadline = if (request.timeout > 0) now() + request.timeout else Long.MAX_VALUE
        repeat(MAX_REDIRECTS + 1) {
            if (url.protocol != "http" && url.protocol != "https") return fail("address not allowed: $url")
            when (access(url.host)) {
                GmConnect.Access.NONE -> {
                    onRefused(url.host)
                    return fail("not allowed to connect to ${url.host} (no @connect for it)")
                }
                GmConnect.Access.ANY -> {
                    val addresses = resolve(url.host)
                    if (addresses.isEmpty() || addresses.any { GmConnect.isLocalAddress(it.address) }) {
                        return fail("${url.host} leads to the local network: @connect has to name it")
                    }
                }
                GmConnect.Access.NAMED -> {}
            }
            val c = (url.openConnection() as HttpURLConnection).also { connection = it }
            if (aborted) return fail("aborted")
            try {
                c.instanceFollowRedirects = false
                c.useCaches = false
                c.requestMethod = method
                val left = (deadline - now()).coerceIn(0L, DEFAULT_TIMEOUT_MS)
                if (left == 0L) throw SocketTimeoutException()
                c.connectTimeout = left.toInt()
                c.readTimeout = left.toInt()
                val names = headers.keys.map { it.lowercase() }
                if ("user-agent" !in names && !userAgent.isNullOrBlank()) c.setRequestProperty("User-Agent", userAgent)
                if ("accept" !in names) c.setRequestProperty("Accept", "*/*")
                for ((name, value) in headers) if (!name.equals("cookie", ignoreCase = true)) c.setRequestProperty(name, value)
                val own = headers.entries.firstOrNull { it.key.equals("cookie", ignoreCase = true) }?.value
                val jar = if (request.anonymous) null else cookies?.get(url.toString())
                listOfNotNull(jar, own).filter { it.isNotBlank() }.joinToString("; ").takeIf { it.isNotEmpty() }?.let { c.setRequestProperty("Cookie", it) }
                body?.let { bytes ->
                    c.doOutput = true
                    if ("content-type" !in names) c.setRequestProperty("Content-Type", "text/plain;charset=UTF-8")
                    c.setFixedLengthStreamingMode(bytes.size)
                    c.outputStream.use { it.write(bytes) }
                }
                val status = c.responseCode
                if (!request.anonymous) c.headerFields.forEach { (name, values) ->
                    if (name.equals("Set-Cookie", ignoreCase = true)) values.forEach { cookies?.set(url.toString(), it) }
                }
                val location = c.getHeaderField("Location")
                if (status in REDIRECTS && location != null) {
                    val next = URL(url, location)
                    if (status == 303 || (status != 307 && status != 308 && method == "POST")) {
                        if (method != "HEAD") method = "GET"
                        body = null
                        headers = headers.filterKeys { !it.startsWith("content-", ignoreCase = true) }
                    }
                    // What was meant for one server is not handed to another.
                    fun port(of: URL) = if (of.port != -1) of.port else of.defaultPort
                    if (!next.host.equals(url.host, ignoreCase = true) || next.protocol != url.protocol || port(next) != port(url)) {
                        headers = headers.filterKeys { !it.equals("authorization", ignoreCase = true) && !it.equals("cookie", ignoreCase = true) }
                    }
                    url = next
                    return@repeat
                }
                return finish(c, url, status, deadline)
            } finally {
                c.disconnect()
            }
        }
        return fail("too many redirects")
    }

    private fun finish(c: HttpURLConnection, url: URL, status: Int, deadline: Long): GmReply {
        val headerText = c.headerFields.entries.filter { it.key != null && !it.key.equals("Set-Cookie", ignoreCase = true) }
            .joinToString("\r\n") { (name, values) -> "${name.lowercase()}: ${values.joinToString(", ")}" }
        val head = GmReply(request.id, "load", status, c.responseMessage.orEmpty(), url.toString(), headerText)
        val total = c.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
        if (total > MAX_BYTES) return GmReply(request.id, "error", error = "the answer is too large")
        val stream = runCatching { if (status >= 400) c.errorStream else c.inputStream }.getOrNull()
        val bytes = if (stream == null || request.method.equals("HEAD", ignoreCase = true)) ByteArray(0)
        else stream.use { read(it, total, deadline, head) } ?: return GmReply(request.id, "error", error = "the answer is too large")
        return if (request.binary) head.copy(body = Base64.getEncoder().encodeToString(bytes), b64 = true, loaded = bytes.size.toLong(), total = total)
        else head.copy(body = String(bytes, GmMessages.charset(request.charset?.let { "charset=$it" } ?: c.contentType)), loaded = bytes.size.toLong(), total = total)
    }

    /** Null when it is more than [MAX_BYTES]. */
    private fun read(input: InputStream, total: Long, deadline: Long, head: GmReply): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        var told = now()
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            out.write(buffer, 0, n)
            if (out.size() > MAX_BYTES) return null
            val time = now()
            if (time > deadline) throw SocketTimeoutException()
            if (time - told >= PROGRESS_MS) {
                told = time
                onProgress(head.copy(type = "progress", loaded = out.size().toLong(), total = total))
            }
        }
    }

    companion object {
        const val MAX_BYTES = 25L * 1024 * 1024
        private const val MAX_REDIRECTS = 10
        private const val DEFAULT_TIMEOUT_MS = 60_000L
        private const val PROGRESS_MS = 250L
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}

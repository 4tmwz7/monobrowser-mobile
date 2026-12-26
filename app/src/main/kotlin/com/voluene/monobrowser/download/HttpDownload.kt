package com.voluene.monobrowser.download

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** The file a download is written to. [size] bytes are there already; writing goes on from the end. */
interface DownloadSink : AutoCloseable {
    val size: Long
    fun truncate(size: Long)
    fun write(buffer: ByteArray, count: Int)

    /** What was written survives a crash after this. */
    fun sync()
}

/** Writing the file failed (no space, the file is gone): trying again does not help. */
class SinkException(cause: Throwable) : IOException(cause.message, cause)

/** Pure rules of a resumable HTTP download (unit-tested). */
object HttpResume {
    /** What the server said about the file last time. */
    data class Validators(val etag: String? = null, val modified: String? = null) {
        /** The value for `If-Range`: a weak ETag must not be used there. */
        val ifRange: String? get() = etag?.takeIf { it.isNotBlank() && !it.startsWith("W/") } ?: modified?.takeIf { it.isNotBlank() }
    }

    sealed interface Plan {
        /** The answer goes on where the file ends. */
        data class Continue(val total: Long) : Plan
        /** The whole file comes from the start. */
        data class Restart(val total: Long) : Plan
        /** Everything is there already. */
        data object Complete : Plan
        /** Ask again without a range. */
        data object AskWhole : Plan
        /** [retry]: may work later. */
        data class Fail(val retry: Boolean) : Plan
    }

    /**
     * What to do with an answer to a request that asked for the bytes from [offset] on (0 = the whole file).
     * [known]: the size seen earlier, -1 = none; [safe]: the request carried an `If-Range`, so a 206 is the same file.
     */
    fun plan(status: Int, offset: Long, known: Long, safe: Boolean, contentRange: String?, contentLength: Long): Plan = when {
        status == 206 && offset > 0 -> {
            val range = parseRange(contentRange)
            when {
                range == null || range.first != offset -> Plan.AskWhole
                // Without a validator only an unchanged size speaks for the same file.
                !safe && (known <= 0 || range.second != known) -> Plan.AskWhole
                else -> Plan.Continue(if (range.second > 0) range.second else known)
            }
        }
        status == 200 || (status == 206 && offset == 0L) -> Plan.Restart(contentLength)
        status == 204 || status == 205 -> Plan.Fail(retry = false)
        status == 416 && offset > 0 -> if (known in 1..offset) Plan.Complete else Plan.AskWhole
        status == 408 || status == 425 || status == 429 || status in 500..599 -> Plan.Fail(retry = true)
        else -> Plan.Fail(retry = false)
    }

    private val PAGE_TYPES = setOf("text/html", "application/xhtml+xml")

    /**
     * A web page came instead of the file (a sign-in page, an error page sent as 200): [expected] is the type the file
     * should be, [name] what it is called.
     */
    fun isPageInstead(expected: String?, name: String, status: Int, contentType: String?, disposition: String?): Boolean {
        if (expected == null || expected in PAGE_TYPES || status != 200) return false
        if (contentType?.substringBefore(';')?.trim()?.lowercase() !in PAGE_TYPES) return false
        if (name.substringAfterLast('.', "").lowercase() in setOf("html", "htm", "xhtml")) return false
        return disposition?.trim()?.startsWith("attachment", ignoreCase = true) != true
    }

    /**
     * The `Referer` for a request to [target] by the rule browsers use (strict-origin-when-cross-origin): the whole
     * address for the same origin, only the origin for another one, nothing from https to a plain connection.
     */
    fun referer(referer: String?, target: String): String? {
        val from = runCatching { URL(referer) }.getOrNull() ?: return null
        val to = runCatching { URL(target) }.getOrNull() ?: return null
        if (from.protocol != "http" && from.protocol != "https") return null
        val origin = "${from.protocol}://${from.host}" + if (from.port < 0 || from.port == from.defaultPort) "" else ":${from.port}"
        val same = from.protocol == to.protocol && from.host.equals(to.host, ignoreCase = true) &&
            (if (from.port < 0) from.defaultPort else from.port) == (if (to.port < 0) to.defaultPort else to.port)
        if (same) return origin + from.file.ifEmpty { "/" }
        if (from.protocol == "https" && to.protocol != "https") return null
        return "$origin/"
    }

    /** `bytes 100-199/200` -> (100, 200); total -1 when it is `*`. */
    fun parseRange(value: String?): Pair<Long, Long>? {
        val m = Regex("""^\s*bytes\s+(\d+)-(\d+)/(\d+|\*)\s*$""", RegexOption.IGNORE_CASE).find(value ?: return null) ?: return null
        val start = m.groupValues[1].toLongOrNull() ?: return null
        return start to (m.groupValues[3].toLongOrNull() ?: -1L)
    }

    /** Milliseconds before try number [attempt] (1 = the first repeat). */
    fun backoff(attempt: Int): Long = (1_000L shl attempt.coerceIn(1, 6)).coerceAtMost(60_000L)
}

/**
 * One try at a download: asks for what is still missing, follows redirects and writes the answer to the [sink]. Blocking;
 * [stop] ends it from another thread.
 */
class HttpDownload(
    private val url: String,
    private val userAgent: String?,
    private val referer: String?,
    /** The `Cookie` header for an address (asked again after a redirect). */
    private val cookies: (url: String) -> String?,
) {
    sealed interface Result {
        data object Done : Result
        data object Stopped : Result
        data class Failed(val retry: Boolean) : Result
    }

    /** The answer that is about to be written, from [url] (after redirects). */
    data class Head(val status: Int, val url: String, val contentType: String?, val disposition: String?)

    interface Listener {
        /** Before anything of the file changes; false: this is not the file. */
        fun onResponse(head: Head): Boolean = true
        /** The file is known: its size (-1 = unknown) and validators. */
        fun onStart(total: Long, validators: HttpResume.Validators)
        fun onProgress(done: Long)
        /** [done] bytes are safely on the disk. */
        fun onSaved(done: Long)
    }

    @Volatile private var stopped = false
    @Volatile private var connection: HttpURLConnection? = null

    fun stop() {
        stopped = true
        runCatching { connection?.disconnect() }
    }

    fun run(sink: DownloadSink, known: Long, validators: HttpResume.Validators, listener: Listener): Result = try {
        transfer(sink, known, validators, listener)
    } catch (_: SinkException) {
        if (stopped) Result.Stopped else Result.Failed(retry = false)
    } catch (_: IOException) {
        if (stopped) Result.Stopped else Result.Failed(retry = true)
    } catch (_: IllegalArgumentException) { // an address or header the connection refuses
        Result.Failed(retry = false)
    }

    private fun transfer(sink: DownloadSink, known: Long, validators: HttpResume.Validators, listener: Listener): Result {
        var offset = sink.size
        repeat(2) {
            val c = open(offset, validators) ?: return if (stopped) Result.Stopped else Result.Failed(retry = false)
            try {
                val plan = HttpResume.plan(
                    c.responseCode, offset, known, validators.ifRange != null, c.getHeaderField("Content-Range"),
                    c.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L,
                )
                if (plan is HttpResume.Plan.Continue || plan is HttpResume.Plan.Restart) {
                    val head = Head(c.responseCode, c.url.toString(), c.getHeaderField("Content-Type"), c.getHeaderField("Content-Disposition"))
                    if (!listener.onResponse(head)) return Result.Failed(retry = false)
                }
                when (plan) {
                    HttpResume.Plan.Complete -> return Result.Done
                    is HttpResume.Plan.Fail -> return if (stopped) Result.Stopped else Result.Failed(plan.retry)
                    HttpResume.Plan.AskWhole -> { offset = 0; return@repeat }
                    is HttpResume.Plan.Continue -> return copy(c, sink, offset, plan.total, listener)
                    is HttpResume.Plan.Restart -> {
                        sinkCall { sink.truncate(0) }
                        return copy(c, sink, 0, plan.total, listener)
                    }
                }
            } finally {
                c.disconnect()
            }
        }
        return Result.Failed(retry = false)
    }

    /** The answer after redirects; null when an address is not http(s), there are too many, or the download was stopped. */
    private fun open(offset: Long, validators: HttpResume.Validators): HttpURLConnection? {
        var at = URL(url)
        var from = referer
        repeat(MAX_REDIRECTS + 1) {
            if (stopped || (at.protocol != "http" && at.protocol != "https")) return null
            val c = (at.openConnection() as HttpURLConnection).also { connection = it }
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            // The bytes as they are: a compressed answer has other offsets than the file.
            c.setRequestProperty("Accept-Encoding", "identity")
            c.setRequestProperty("Accept", "*/*")
            userAgent?.takeIf { it.isNotBlank() }?.let { c.setRequestProperty("User-Agent", it) }
            // Cut down once, it stays so for the hops after.
            from = HttpResume.referer(from, at.toString())
            from?.let { c.setRequestProperty("Referer", it) }
            cookies(at.toString())?.takeIf { it.isNotBlank() }?.let { c.setRequestProperty("Cookie", it) }
            if (offset > 0) {
                c.setRequestProperty("Range", "bytes=$offset-")
                validators.ifRange?.let { c.setRequestProperty("If-Range", it) }
            }
            val location = if (c.responseCode in REDIRECTS) c.getHeaderField("Location") else null
            if (location == null) return c
            c.disconnect()
            at = URL(at, location)
        }
        return null
    }

    private fun copy(c: HttpURLConnection, sink: DownloadSink, from: Long, total: Long, listener: Listener): Result {
        listener.onStart(total, HttpResume.Validators(c.getHeaderField("ETag"), c.getHeaderField("Last-Modified")))
        var done = from
        var saved = from
        listener.onProgress(done)
        val buffer = ByteArray(64 * 1024)
        try {
            c.inputStream.use { input ->
                while (!stopped) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    sinkCall { sink.write(buffer, n) }
                    done += n
                    listener.onProgress(done)
                    if (done - saved >= SYNC_EVERY) {
                        sinkCall { sink.sync() }
                        saved = done
                        listener.onSaved(done)
                    }
                }
            }
        } finally {
            // Also when the connection broke: what came so far is kept for the next try.
            runCatching { sink.sync() }.onSuccess { listener.onSaved(done) }
        }
        return when {
            total > 0 && done >= total -> Result.Done
            stopped -> Result.Stopped
            total > 0 -> Result.Failed(retry = true) // cut off
            else -> Result.Done
        }
    }

    private inline fun sinkCall(block: () -> Unit) = try { block() } catch (e: IOException) { throw SinkException(e) }

    private companion object {
        const val TIMEOUT_MS = 30_000
        const val MAX_REDIRECTS = 10
        const val SYNC_EVERY = 4L * 1024 * 1024
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}

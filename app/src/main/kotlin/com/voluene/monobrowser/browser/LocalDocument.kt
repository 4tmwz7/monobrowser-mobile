package com.voluene.monobrowser.browser

import android.content.ContentResolver
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.OpenableColumns
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * A file another app asked the browser to show (a `content://` VIEW intent). The WebView has no content access; the
 * app reads the stream itself and hands the text over with no base URL, so the page has an opaque origin. The content
 * is untrusted and private: it lives in memory for its tab only, never in history or in the saved session (a
 * `content://` grant does not survive the process, so there is nothing to reload).
 */
class LocalDocument(val name: String, val html: String, val mimeType: String)

sealed interface LocalDocumentResult {
    class Loaded(val document: LocalDocument) : LocalDocumentResult
    data object TooLarge : LocalDocumentResult
    data object Denied : LocalDocumentResult
    /** Not HTML, XHTML or text (a wildcard or missing type that turned out to be something else). */
    data object Unsupported : LocalDocumentResult
    data object Failed : LocalDocumentResult
}

/** The parts without Android classes (unit-tested). */
object LocalDocumentContent {
    const val MAX_BYTES = 10 * 1024 * 1024
    private const val MAX_NAME = 120
    private const val HTML = "text/html"
    private const val XHTML = "application/xhtml+xml"
    private const val TEXT = "text/plain"
    private val TYPES = setOf(HTML, XHTML, TEXT)

    /** `Text/HTML; charset=x` -> `text/html`; null when there is no type. */
    fun normalizeType(type: String?): String? = type?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    fun isSupported(type: String?): Boolean = normalizeType(type) in TYPES

    /** No type, a wildcard (any/any, text/any) or "some bytes": the manifest matches these, they say nothing exact. */
    private fun isVague(type: String?): Boolean = type == null || type.endsWith("/*") || type == "application/octet-stream"

    /**
     * What is known before reading: the sender's type, or the provider's when that one is vague. A supported type to
     * show as it is, "" when only the content can tell ([sniff]), null for something the app does not show.
     */
    fun knownType(declared: String?, provider: () -> String?): String? {
        val sent = normalizeType(declared)
        val type = if (isVague(sent)) normalizeType(provider()) else sent
        return when {
            isVague(type) -> ""
            type in TYPES -> type
            // Asked for "as text": any other kind of text is shown as plain text.
            sent == "text/*" && type?.startsWith("text/") == true -> TEXT
            else -> null
        }
    }

    private val MARKUP_SKIP = Regex("""^(\s+|<!--.*?-->|<\?xml.*?\?>)+""", RegexOption.DOT_MATCHES_ALL)

    /** The type of a file nobody named: HTML, XHTML or text by its start; null for binary data. */
    fun sniff(bytes: ByteArray): String? {
        val start = bytes.copyOf(minOf(bytes.size, 4096))
        val head = decode(start, markup = false)
        if (head.startsWith("%PDF") || head.any { it < ' ' && it !in "\t\n\r\u000C\u001B" }) return null
        val markup = head.replace(MARKUP_SKIP, "")
        return when {
            markup.startsWith("<!doctype html", ignoreCase = true) || markup.startsWith("<html", ignoreCase = true) ->
                if (head.contains("http://www.w3.org/1999/xhtml") && head.trimStart().startsWith("<?xml")) XHTML else HTML
            else -> TEXT
        }
    }

    /**
     * Whether "reload" draws the file again: the tab is on it, and what the WebView shows is not the error or warning
     * page for [failedUrl] (which is retried instead).
     */
    fun reloadsDocument(showsDocument: Boolean, failedUrl: String?, shownUrl: String?): Boolean =
        showsDocument && (failedUrl == null || failedUrl != shownUrl)

    /** All of [input], or null when it is longer than [max] bytes. Stops with an IOException once [expired]. */
    fun readCapped(input: InputStream, max: Int = MAX_BYTES, expired: () -> Boolean = { false }): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            if (expired()) throw IOException("timed out")
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (n > max - out.size()) return null
            out.write(buffer, 0, n)
        }
    }

    private val META_CHARSET = Regex("""<meta[^>]{0,200}?charset\s*=\s*["']?\s*([A-Za-z0-9_:.-]+)""", RegexOption.IGNORE_CASE)

    /** A byte order mark wins, then (markup only) a `<meta charset>` near the start, else UTF-8. */
    fun decode(bytes: ByteArray, markup: Boolean): String {
        fun starts(vararg mark: Int) = bytes.size >= mark.size && mark.indices.all { bytes[it] == mark[it].toByte() }
        fun skip(n: Int, charset: Charset) = String(bytes, n, bytes.size - n, charset)
        if (starts(0xEF, 0xBB, 0xBF)) return skip(3, Charsets.UTF_8)
        if (starts(0xFE, 0xFF)) return skip(2, Charsets.UTF_16BE)
        if (starts(0xFF, 0xFE)) return skip(2, Charsets.UTF_16LE)
        val declared = if (!markup) null else {
            val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
            META_CHARSET.find(head)?.groupValues?.get(1)
                // A meta tag read as single bytes cannot be UTF-16.
                ?.takeUnless { it.startsWith("utf-16", ignoreCase = true) }
                ?.let { runCatching { Charset.forName(it) }.getOrNull() }
        }
        return String(bytes, declared ?: Charsets.UTF_8)
    }

    fun escapeHtml(text: String): String {
        val out = StringBuilder(text.length + text.length / 8)
        for (c in text) {
            when (c) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    /** A file name for the tab and the address field: no control or direction-changing characters. */
    fun cleanName(name: String?): String =
        name.orEmpty().filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.trim().take(MAX_NAME)

    /** What the WebView loads: markup as it is, plain text escaped into a page that cannot run or fetch anything. */
    fun build(name: String, type: String, bytes: ByteArray): LocalDocument {
        if (type != TEXT) return LocalDocument(name, decode(bytes, markup = true), type)
        val html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
            "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'\">" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
            "<meta name=\"color-scheme\" content=\"light dark\"><title>" + escapeHtml(name) + "</title></head>" +
            "<body><pre style=\"white-space:pre-wrap;overflow-wrap:anywhere\">\n" + escapeHtml(decode(bytes, markup = false)) +
            "</pre></body></html>"
        return LocalDocument(name, html, HTML)
    }
}

/** Reads a `content://` document off the main thread, with a size cap and a timeout. */
object LocalDocumentReader {
    private const val TIMEOUT_MS = 10_000L

    suspend fun read(resolver: ContentResolver, uri: Uri, declaredType: String?): LocalDocumentResult {
        val done = CompletableDeferred<LocalDocumentResult>()
        val signal = CancellationSignal()
        val open = AtomicReference<AssetFileDescriptor?>()
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        // Its own thread, not a dispatcher: a provider that never answers would hold a shared pool thread for good.
        thread(name = "local-document", isDaemon = true) {
            done.complete(readBlocking(resolver, uri, declaredType, signal, open, deadline))
        }
        return try {
            withTimeoutOrNull(TIMEOUT_MS) { done.await() } ?: LocalDocumentResult.Failed
        } finally {
            if (!done.isCompleted) {
                runCatching { signal.cancel() }
                runCatching { open.get()?.close() }
            }
        }
    }

    private fun readBlocking(
        resolver: ContentResolver,
        uri: Uri,
        declaredType: String?,
        signal: CancellationSignal,
        open: AtomicReference<AssetFileDescriptor?>,
        deadline: Long,
    ): LocalDocumentResult = try {
        val known = LocalDocumentContent.knownType(declaredType) { resolver.getType(uri) }
        if (known == null) {
            LocalDocumentResult.Unsupported
        } else {
            val name = runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null, signal)
                    ?.use {
                        // By name: a provider may ignore the projection and return its own columns.
                        val column = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (column >= 0 && it.moveToFirst()) it.getString(column) else null
                    }
            }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
            val descriptor = resolver.openAssetFileDescriptor(uri, "r", signal)
            if (descriptor == null) {
                LocalDocumentResult.Failed
            } else {
                open.set(descriptor)
                descriptor.use {
                    // Cancelled while opening: the caller may have looked for the descriptor before it was set.
                    if (signal.isCanceled) return LocalDocumentResult.Failed
                    val bytes = if (it.length > LocalDocumentContent.MAX_BYTES) null else it.createInputStream().use { stream ->
                        LocalDocumentContent.readCapped(stream) { signal.isCanceled || SystemClock.elapsedRealtime() > deadline }
                    }
                    if (bytes == null) {
                        LocalDocumentResult.TooLarge
                    } else {
                        val type = known.ifEmpty { LocalDocumentContent.sniff(bytes) }
                        if (type == null) LocalDocumentResult.Unsupported
                        else LocalDocumentResult.Loaded(LocalDocumentContent.build(LocalDocumentContent.cleanName(name).ifEmpty { type }, type, bytes))
                    }
                }
            }
        }
    } catch (_: SecurityException) {
        LocalDocumentResult.Denied
    } catch (_: OutOfMemoryError) {
        LocalDocumentResult.TooLarge
    } catch (_: Exception) {
        // Whatever a foreign provider throws (no such file, a broken pipe, a cancelled query, a runtime error).
        LocalDocumentResult.Failed
    }
}

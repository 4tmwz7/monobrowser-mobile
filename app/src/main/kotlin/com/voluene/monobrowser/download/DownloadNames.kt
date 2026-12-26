package com.voluene.monobrowser.download

import android.webkit.MimeTypeMap
import java.net.URLDecoder

/** Where a file name came from, best first. */
enum class NameSource { DISPOSITION, HINT, URL, NONE }

/** [uncertain]: there is no extension to go by, so the server's answer (or the bytes) may name the file better. */
data class DownloadName(val name: String, val source: NameSource, val uncertain: Boolean)

/**
 * File names of downloads (unit-tested). Unlike `URLUtil.guessFileName` it never invents `.bin` and never replaces a real
 * extension; a name without one stays without one. The two maps are the system's in the app.
 */
class DownloadNames(
    private val extensionOfMime: (String) -> String? = { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) },
    private val mimeOfExtension: (String) -> String? = { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) },
) {
    /**
     * The name of a download: what Content-Disposition says, else [hint] (the link's `download` attribute), else the last
     * part of the address, else "download".
     */
    fun resolve(url: String, contentDisposition: String?, hint: String?, mimeType: String?): DownloadName {
        val extension = extensionFor(mimeType)
        BlobDownload.fileNameFromDisposition(contentDisposition)?.let { return explicit(it, NameSource.DISPOSITION, extension) }
        BlobDownload.sanitize(hint)?.let { return explicit(it, NameSource.HINT, extension) }
        val segment = urlSegment(url) ?: return explicit(FALLBACK, NameSource.NONE, extension)
        val last = segment.substringAfterLast('.', "").lowercase()
        if (last in SCRIPTS) {
            val stem = segment.substringBeforeLast('.')
            return if (extension != null) DownloadName("$stem.$extension", NameSource.URL, false) else DownloadName(stem, NameSource.URL, true)
        }
        // A short one with a letter ("7z", "mp3"; not the "3" of "app-1.2.3") or one the system knows.
        if ('.' in segment && (plausible(last, 8) || mimeOfExtension(last) != null || last == extension)) return DownloadName(segment, NameSource.URL, false)
        return if (extension != null) DownloadName("$segment.$extension", NameSource.URL, false) else DownloadName(segment, NameSource.URL, true)
    }

    /**
     * The name once the server has answered: [current] was guessed from what the WebView said about [url]; the answer came
     * from [finalUrl] (after redirects) with [contentDisposition] and [mimeType].
     */
    fun settle(current: DownloadName, url: String, finalUrl: String, contentDisposition: String?, mimeType: String?): DownloadName {
        val answered = resolve(finalUrl, contentDisposition, null, mimeType)
        if (answered.source == NameSource.DISPOSITION) {
            return if (current.source == NameSource.DISPOSITION && !current.uncertain) current else answered
        }
        if (!current.uncertain) return current
        // A name the page or the server chose stays; only its extension is added.
        if (current.source == NameSource.HINT || current.source == NameSource.DISPOSITION) {
            return resolve(url, null, current.name, mimeType).copy(source = current.source)
        }
        // The final address counts only when it names a file itself (not an id on a download server).
        return if (resolve(finalUrl, null, null, null).uncertain) resolve(url, null, null, mimeType) else answered
    }

    /** The name of a file whose bytes are at hand (`data:` and `blob:`): [suggested], else [fallback], with an extension. */
    fun forData(suggested: String?, fallback: String, mimeType: String?, head: ByteArray): String {
        val base = BlobDownload.sanitize(suggested)
        if (base != null && extensionOf(base) != null) return base
        val extension = extensionFor(mimeType) ?: FileMagic.extension(head)
        val name = base ?: fallback
        return if (extension != null) "$name.$extension" else name
    }

    /**
     * The type a file called [name] is stored with. It goes by the extension: MediaStore appends another one to a name
     * that does not match its type.
     */
    fun typeFor(name: String, mimeType: String?): String {
        val extension = extensionOf(name)?.lowercase()
        if (extension != null) mimeOfExtension(extension)?.let { return it }
        val type = concrete(mimeType) ?: return OCTET
        return if (extension == null || extensionOfMime(type) == null) type else OCTET
    }

    /** The extension of a name that was given (not guessed from an address); null when it has none. */
    fun extensionOf(name: String): String? {
        val extension = name.substringAfterLast('.', "")
        if (extension.isEmpty() || name.length == extension.length + 1) return null
        return extension.takeIf { plausible(it, 16) || mimeOfExtension(it.lowercase()) != null }
    }

    private fun plausible(extension: String, max: Int) = extension.length in 1..max &&
        extension.all { it.code < 128 && (it.isLetterOrDigit() || (max > 8 && (it == '-' || it == '_'))) } && extension.any { it.isLetter() }

    private fun extensionFor(mimeType: String?): String? =
        concrete(mimeType)?.let(extensionOfMime)?.takeIf { it.isNotBlank() && it != "bin" }

    private fun explicit(name: String, source: NameSource, extension: String?): DownloadName {
        if (extensionOf(name) != null) return DownloadName(name, source, false)
        return if (extension != null) DownloadName("$name.$extension", source, false) else DownloadName(name, source, true)
    }

    private fun urlSegment(url: String): String? {
        if (!url.startsWith("http:", ignoreCase = true) && !url.startsWith("https:", ignoreCase = true)) return null
        val path = url.substringBefore('#').substringBefore('?').substringAfter("://", "").substringAfter('/', "")
        val segment = path.substringAfterLast('/')
        return BlobDownload.sanitize(runCatching { URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8") }.getOrDefault(segment))
    }

    companion object {
        const val OCTET = "application/octet-stream"
        private const val FALLBACK = "download"

        /** Types that say nothing about a file. */
        private val GENERIC = setOf(
            "*/*", OCTET, "binary/octet-stream", "application/force-download", "application/x-download", "application/download",
            "application/unknown",
        )
        private val SCRIPTS = setOf("php", "asp", "aspx", "jsp", "cgi", "do", "action", "ashx")

        /** The type without parameters; null when it says nothing. `image/…*` counts (see [concrete]). */
        fun known(mimeType: String?): String? =
            mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { '/' in it && it !in GENERIC }

        /** [known] without wildcards: one type. */
        fun concrete(mimeType: String?): String? = known(mimeType)?.takeIf { !it.endsWith("/*") }

        /** "name (n).ext". */
        fun numbered(name: String, n: Int): String {
            val dot = name.lastIndexOf('.')
            val extended = dot > 0 && name.length - dot in 2..17 && name.indexOf(' ', dot) < 0
            return if (extended) "${name.substring(0, dot)} ($n)${name.substring(dot)}" else "$name ($n)"
        }

        /** [actual] is [wanted], perhaps with a copy number. */
        fun isCopyOf(actual: String, wanted: String): Boolean {
            if (actual == wanted) return true
            val n = Regex(""" \((\d+)\)""").findAll(actual).lastOrNull()?.groupValues?.get(1)?.toIntOrNull() ?: return false
            return numbered(wanted, n) == actual
        }
    }
}

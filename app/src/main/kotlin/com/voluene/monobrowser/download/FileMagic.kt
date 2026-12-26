package com.voluene.monobrowser.download

import kotlinx.serialization.json.Json

/** A file's extension from its first bytes, for a download nobody named properly (unit-tested). Only clear cases. */
object FileMagic {
    /** As many bytes are enough. */
    const val HEAD = 4096

    /** [head]: the first [HEAD] bytes, or the whole file when it is shorter. Null when it is not recognised. */
    fun extension(head: ByteArray): String? {
        fun at(offset: Int, vararg bytes: Int) =
            head.size >= offset + bytes.size && bytes.indices.all { head[offset + it] == bytes[it].toByte() }
        fun at(offset: Int, text: String) = head.size >= offset + text.length && text.indices.all { head[offset + it] == text[it].code.toByte() }
        return when {
            at(0, "%PDF-") -> "pdf"
            at(0, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "png"
            at(0, 0xFF, 0xD8, 0xFF) -> "jpg"
            at(0, "GIF87a") || at(0, "GIF89a") -> "gif"
            at(0, "RIFF") && at(8, "WEBP") -> "webp"
            at(0, "RIFF") && at(8, "WAVE") -> "wav"
            at(0, "RIFF") && at(8, "AVI ") -> "avi"
            // "BM" alone is too little: the reserved bytes and a known header size too.
            at(0, "BM") && at(6, 0, 0, 0, 0) && head.size > 17 && head[14].toInt() in setOf(12, 40, 52, 56, 108, 124) && at(15, 0, 0, 0) -> "bmp"
            at(4, "ftyp") -> isoMedia(head)
            at(0, 0x1A, 0x45, 0xDF, 0xA3) -> text(head).let { if ("webm" in it) "webm" else if ("matroska" in it) "mkv" else null }
            at(0, "ID3") || isMp3Frame(head) -> "mp3"
            at(0, "OggS") -> "ogg"
            at(0, "fLaC") -> "flac"
            at(0, 0x50, 0x4B, 0x03, 0x04) -> zip(head)
            at(0, 0x52, 0x61, 0x72, 0x21, 0x1A, 0x07) -> "rar"
            at(0, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> "7z"
            at(0, 0x1F, 0x8B, 0x08) -> "gz"
            at(0, 0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00) -> "xz"
            at(0, "BZh") && at(4, 0x31, 0x41, 0x59, 0x26, 0x53, 0x59) -> "bz2"
            at(0, 0x28, 0xB5, 0x2F, 0xFD) -> "zst"
            else -> markup(head)
        }
    }

    private fun text(bytes: ByteArray) = String(bytes, Charsets.ISO_8859_1)

    private fun isoMedia(head: ByteArray): String? {
        if (head.size < 12) return null
        val brand = text(head.copyOfRange(8, 12))
        val size = ((head[2].toInt() and 0xFF) shl 8) or (head[3].toInt() and 0xFF)
        val compatible = if (size in 16..head.size) text(head.copyOfRange(16, size)) else ""
        return when {
            brand == "avif" || brand == "avis" -> "avif"
            brand == "mif1" || brand == "msf1" -> if ("avif" in compatible) "avif" else "heic"
            brand in setOf("heic", "heix", "hevc", "heim", "heis") -> "heic"
            brand == "qt  " -> "mov"
            brand == "M4A " || brand == "M4B " -> "m4a"
            brand.startsWith("3gp") || brand.startsWith("3g2") -> "3gp"
            brand in setOf("isom", "iso2", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1", "dash", "M4V ", "MSNV") -> "mp4"
            else -> null
        }
    }

    /** An MPEG layer III frame header (a file without an ID3 tag). */
    private fun isMp3Frame(head: ByteArray): Boolean {
        if (head.size < 4 || head[0] != 0xFF.toByte()) return false
        val second = head[1].toInt() and 0xFF
        val third = head[2].toInt() and 0xFF
        return second in setOf(0xFB, 0xFA, 0xF3, 0xF2) && third shr 4 in 1..14 && third shr 2 and 3 != 3
    }

    /** A zip, or what is built on one: the names of the first entries tell. */
    private fun zip(head: ByteArray): String? {
        val all = text(head)
        val entries = ArrayList<String>()
        var at = all.indexOf("PK\u0003\u0004")
        while (at >= 0 && at + 30 <= head.size) {
            val length = (head[at + 26].toInt() and 0xFF) or ((head[at + 27].toInt() and 0xFF) shl 8)
            entries += all.substring(at + 30, minOf(all.length, at + 30 + length))
            at = all.indexOf("PK\u0003\u0004", at + 4)
        }
        val first = entries.firstOrNull() ?: return "zip"
        if (first == "mimetype") {
            // Stored as it is, right after the name.
            return when {
                "mimetypeapplication/epub+zip" in all -> "epub"
                "mimetypeapplication/vnd.oasis.opendocument.text" in all -> "odt"
                "mimetypeapplication/vnd.oasis.opendocument.spreadsheet" in all -> "ods"
                "mimetypeapplication/vnd.oasis.opendocument.presentation" in all -> "odp"
                else -> "zip"
            }
        }
        if (entries.any { it == "[Content_Types].xml" }) {
            return when {
                entries.any { it.startsWith("word/") } -> "docx"
                entries.any { it.startsWith("xl/") } -> "xlsx"
                entries.any { it.startsWith("ppt/") } -> "pptx"
                else -> null // an Office file, but which one is further on
            }
        }
        return when {
            entries.any { it == "AndroidManifest.xml" || it == "classes.dex" || it.startsWith("META-INF/com/android/") } -> "apk"
            first.startsWith("META-INF/") && entries.any { it.endsWith(".class") } -> "jar"
            first.startsWith("META-INF/") -> null // a jar or an apk
            else -> "zip"
        }
    }

    private fun markup(head: ByteArray): String? {
        val start = String(head, Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
        fun begins(prefix: String) = start.startsWith(prefix, ignoreCase = true)
        return when {
            begins("<!doctype html") || begins("<html>") || begins("<html ") -> "html"
            begins("<?xml") -> if ("<svg" in start) "svg" else "xml"
            begins("<svg ") || begins("<svg>") -> "svg"
            else -> if (isJson(head, start.trimEnd())) "json" else null
        }
    }

    /** Only a whole file that parses, and starts like nothing else does. */
    private fun isJson(head: ByteArray, text: String): Boolean {
        if (head.size >= HEAD || !Regex("""^(\{\s*["}]|\[\s*[\[{"])""").containsMatchIn(text)) return false
        return runCatching { Json.parseToJsonElement(text) }.isSuccess
    }
}

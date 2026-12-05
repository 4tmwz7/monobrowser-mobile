package com.voluene.monobrowser.adblock

/** Maps a WebView request onto the resource types the filter engine understands. Pure, unit-tested. */
object ResourceTypes {
    private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "gif", "webp", "svg", "ico", "avif", "bmp")
    private val MEDIA_EXT = setOf("mp4", "webm", "mp3", "m4a", "ogg", "wav", "m3u8", "mpd")
    private val FONT_EXT = setOf("woff", "woff2", "ttf", "otf", "eot")
    private val SCRIPT_EXT = setOf("js", "mjs")

    /** Engine (adblock-rust) request type name. */
    fun engineName(type: ResourceType): String = when (type) {
        ResourceType.DOCUMENT -> "document"
        ResourceType.SUBDOCUMENT -> "sub_frame"
        ResourceType.SCRIPT -> "script"
        ResourceType.STYLESHEET -> "stylesheet"
        ResourceType.IMAGE -> "image"
        ResourceType.MEDIA -> "media"
        ResourceType.FONT -> "font"
        ResourceType.XHR -> "xhr"
        ResourceType.OTHER -> "other"
    }

    /**
     * @param path URL path (a query/fragment is ignored)
     * @param headers request headers; looked up case-insensitively
     *
     * Runs for every subresource request of every page (hundreds per load, on WebView IO threads): one pass over the
     * headers and index arithmetic on the path instead of chains of substring copies, so a page load does not feed the
     * garbage collector thousands of short-lived strings.
     */
    fun guess(isMainFrame: Boolean, path: String?, headers: Map<String, String>): ResourceType {
        if (isMainFrame) return ResourceType.DOCUMENT
        var dest = ""
        var acceptRaw = ""
        var requestedWith = ""
        for ((key, value) in headers) {
            when {
                key.equals("Sec-Fetch-Dest", ignoreCase = true) -> dest = value
                key.equals("Accept", ignoreCase = true) -> acceptRaw = value
                key.equals("X-Requested-With", ignoreCase = true) -> requestedWith = value
            }
        }

        // Sec-Fetch-Dest is the most reliable signal when the WebView provides it (lowercase() of an already
        // lowercase value returns the same instance: no copy in the usual case).
        when (dest.lowercase()) {
            "script", "worker", "sharedworker", "serviceworker" -> return ResourceType.SCRIPT
            "style" -> return ResourceType.STYLESHEET
            "image" -> return ResourceType.IMAGE
            "font" -> return ResourceType.FONT
            "audio", "video", "track" -> return ResourceType.MEDIA
            "iframe", "frame", "embed", "object" -> return ResourceType.SUBDOCUMENT
            "document" -> return ResourceType.DOCUMENT
        }

        val ext = extension(path)
        val accept = acceptRaw.lowercase()
        return when {
            ext in SCRIPT_EXT -> ResourceType.SCRIPT
            ext == "css" -> ResourceType.STYLESHEET
            ext in FONT_EXT -> ResourceType.FONT
            ext in MEDIA_EXT -> ResourceType.MEDIA
            ext in IMAGE_EXT || accept.startsWith("image/") -> ResourceType.IMAGE
            accept.startsWith("text/css") -> ResourceType.STYLESHEET
            accept.contains("text/html") -> ResourceType.SUBDOCUMENT
            requestedWith.equals("xmlhttprequest", ignoreCase = true) -> ResourceType.XHR
            // fetch()/XHR typically send "*/*" with no file extension.
            accept == "*/*" && ext.isEmpty() -> ResourceType.XHR
            else -> ResourceType.OTHER
        }
    }

    /**
     * Lower-case extension of the path's last segment ("" when there is none), ignoring a query or fragment. Only
     * a short extension is copied; a long one (never a known type) is reported as [LONG_EXT].
     */
    internal fun extension(path: String?): String {
        if (path.isNullOrEmpty()) return ""
        var end = path.length
        val query = path.indexOf('?')
        if (query >= 0) end = query
        val fragment = path.indexOf('#')
        if (fragment in 0 until end) end = fragment
        if (end == 0) return ""
        val slash = path.lastIndexOf('/', end - 1)
        if (slash < 0) return ""
        val dot = path.lastIndexOf('.', end - 1)
        if (dot <= slash) return ""
        val length = end - dot - 1
        if (length == 0) return ""
        if (length > MAX_EXT) return LONG_EXT
        return path.substring(dot + 1, end).lowercase()
    }

    private const val MAX_EXT = 5
    /** Stands for an extension longer than any known one: not empty, matches nothing. */
    private const val LONG_EXT = "\u0000"
}

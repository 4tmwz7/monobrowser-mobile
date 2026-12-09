package com.voluene.monobrowser.adblock

import com.voluene.monobrowser.util.DataUrl
import java.util.concurrent.ConcurrentHashMap

/** What the ad blocker decides for one subresource request. */
sealed interface BlockDecision {
    /** Let the request through. */
    data object Allow : BlockDecision

    /** Answer with an empty response. */
    data object Block : BlockDecision

    /** Answer with a stand-in resource (`$redirect=noopjs`, `$redirect-rule=...`) instead of an empty response. */
    class Redirect(val mimeType: String, val body: ByteArray) : BlockDecision {
        /** Text types are served as UTF-8; images, audio and video carry no charset. */
        val encoding: String?
            get() = if (mimeType.startsWith("text/") || mimeType.endsWith("javascript") || mimeType.endsWith("json")) "utf-8" else null

        /**
         * Scripts, fetches and `crossorigin` images need these to accept a cross-origin answer; the stand-in carries no
         * data, so opening it to every origin leaks nothing.
         */
        val headers: Map<String, String> get() = HEADERS

        private companion object {
            val HEADERS = mapOf(
                "Access-Control-Allow-Origin" to "*",
                "Cross-Origin-Resource-Policy" to "cross-origin",
                "Cache-Control" to "no-store",
            )
        }
    }
}

/** Decodes the raw answer of the native `check` (null = allow, "" = block, a `data:` URL = redirect resource). */
internal object NativeVerdict {
    private const val MAX_CACHED = 64

    /** The engine only ever returns its own few bundled resources, so decoding each once is enough. */
    private val redirects = ConcurrentHashMap<String, BlockDecision.Redirect>()

    fun parse(raw: String?): BlockDecision = when {
        raw == null -> BlockDecision.Allow
        raw.isEmpty() -> BlockDecision.Block
        else -> redirects[raw] ?: decode(raw)
    }

    private fun decode(raw: String): BlockDecision {
        // A malformed resource still blocks the request.
        val data = DataUrl.parse(raw) ?: return BlockDecision.Block
        val redirect = BlockDecision.Redirect(data.mimeType, data.bytes)
        if (redirects.size < MAX_CACHED) redirects[raw] = redirect
        return redirect
    }
}

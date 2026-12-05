package com.voluene.monobrowser.browser

/**
 * When the window may be in HDR colour mode. Pure: unit-tested without a device.
 *
 * HDR (`ActivityInfo.COLOR_MODE_HDR`) dims SDR white in the whole window to leave headroom for highlights, so it is
 * only ever on while a page element (a video) is shown full screen on black - never for the browsing UI, never in a
 * picture-in-picture window (the system composes that as SDR) and never while the app is not in front.
 */
object HdrPolicy {
    /** `Window.setColorMode` / `Display.isHdr` exist from Android 8.0. */
    const val MIN_SDK = 26

    /** After the window leaves HDR, screen copies wait this long (the first frames may still be tone-mapped HDR). */
    const val SETTLE_MS = 600L

    data class State(
        val sdk: Int,
        /** The window's display reports HDR and at least one HDR type. */
        val displayHdr: Boolean,
        /** The "HDR video" setting. */
        val enabled: Boolean,
        /** A page element is full screen. */
        val fullScreen: Boolean,
        val pictureInPicture: Boolean,
        /** The activity is resumed (in front). */
        val resumed: Boolean,
    )

    fun displaySupportsHdr(sdk: Int, isHdr: Boolean, hdrTypes: IntArray?): Boolean =
        sdk >= MIN_SDK && isHdr && hdrTypes != null && hdrTypes.isNotEmpty()

    fun wantHdr(state: State): Boolean =
        state.sdk >= MIN_SDK && state.displayHdr && state.enabled && state.fullScreen && !state.pictureInPicture && state.resumed

    /**
     * Copying the page from the screen (tab previews) is skipped while the window is in HDR, and for [SETTLE_MS]
     * after it left HDR: a PQ/HLG surface copied into an 8-bit bitmap gives a washed-out preview.
     */
    fun skipScreenCopy(hdrOn: Boolean, nowMs: Long, hdrOffAtMs: Long): Boolean =
        hdrOn || nowMs - hdrOffAtMs < SETTLE_MS
}

/** The window's display and HDR, read from Android (thin wrapper around [HdrPolicy.displaySupportsHdr]). */
object HdrDisplay {
    @Suppress("DEPRECATION")
    fun display(context: android.content.Context): android.view.Display? = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 30) context.display
        else (context.getSystemService(android.content.Context.WINDOW_SERVICE) as? android.view.WindowManager)?.defaultDisplay
    }.getOrNull()

    /** [config] only keys a recomposition (the app moved to another display / the display changed). */
    @Suppress("DEPRECATION", "UNUSED_PARAMETER")
    fun supported(context: android.content.Context, config: android.content.res.Configuration? = null): Boolean {
        if (android.os.Build.VERSION.SDK_INT < HdrPolicy.MIN_SDK) return false
        val display = display(context) ?: return false
        return runCatching {
            HdrPolicy.displaySupportsHdr(android.os.Build.VERSION.SDK_INT, display.isHdr, display.hdrCapabilities?.supportedHdrTypes)
        }.getOrDefault(false)
    }

    /** One line for the log / a bug report: what this display can do. */
    fun describe(context: android.content.Context): String {
        if (android.os.Build.VERSION.SDK_INT < HdrPolicy.MIN_SDK) return "api<26"
        val display = display(context) ?: return "no display"
        return runCatching {
            @Suppress("DEPRECATION")
            val types = display.hdrCapabilities?.supportedHdrTypes?.joinToString(",") ?: "-"
            "hdr=${display.isHdr} types=[$types] wideColorGamut=${display.isWideColorGamut}"
        }.getOrDefault("unknown")
    }
}

package com.voluene.monobrowser.browser

import android.os.Bundle
import android.os.Parcel
import android.webkit.WebView

/**
 * Serialises `WebView.saveState` bundles (back/forward list, scroll) so sleeping tabs survive process death.
 * Never throws: the blob comes from whatever WebView provider was installed when it was written, and a provider that
 * cannot save or read it must cost the tab its history, not crash the app.
 */
object WebViewState {
    /** The WebView's state (main thread: WebView calls). Null when the WebView has nothing to save or fails. */
    fun captureBundle(webView: WebView): Bundle? = runCatching {
        val bundle = Bundle()
        if (webView.saveState(bundle) == null) null else bundle
    }.getOrNull()

    /** Flattens a captured bundle (any thread; nobody may change the bundle meanwhile). */
    fun marshall(bundle: Bundle): ByteArray? {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(bundle)
            parcel.marshall()
        } catch (_: Throwable) {
            null
        } finally {
            parcel.recycle()
        }
    }

    fun capture(webView: WebView): ByteArray? = captureBundle(webView)?.let(::marshall)

    fun toBundle(bytes: ByteArray): Bundle? {
        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            parcel.readBundle(WebViewState::class.java.classLoader)
        } catch (_: Throwable) {
            null
        } finally {
            parcel.recycle()
        }
    }

    /** Applies a saved state; false (and the caller loads the URL instead) when the WebView rejects it. */
    fun restore(webView: WebView, bundle: Bundle): Boolean =
        runCatching { webView.restoreState(bundle) != null }.getOrDefault(false)
}

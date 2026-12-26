package com.voluene.monobrowser.browser

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.R
import com.voluene.monobrowser.download.BlobDownload
import com.voluene.monobrowser.download.DownloadEngine
import com.voluene.monobrowser.download.DownloadHints
import com.voluene.monobrowser.download.DownloadNameScript
import com.voluene.monobrowser.download.DownloadNames
import com.voluene.monobrowser.download.DownloadRepository
import com.voluene.monobrowser.pdf.PdfLayout
import com.voluene.monobrowser.util.UrlUtils
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Downloads started from pages: link downloads (with the tab's cookies and referer; see [DownloadRepository] for who does them),
 * `data:` and `blob:` downloads written by the app, "Save image", and the "Downloaded x - Open" message when a
 * download has finished. The repository itself ([downloads]) is the one the Downloads screen shows.
 */
internal class DownloadController(private val core: TabCore, val downloads: DownloadRepository) {
    /** Finished downloads of the system's DownloadManager: "Downloaded x · Open". */
    private val receiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
            val id = intent.getLongExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id < 0) return
            // Without the notification permission there is no progress service to tell the widget.
            com.voluene.monobrowser.widget.WidgetUpdates.refresh(core.app, com.voluene.monobrowser.widget.WidgetKind.DOWNLOADS)
            core.scope.launch {
                val item = withContext(Dispatchers.IO) { runCatching { downloads.item(id) }.getOrNull() } ?: return@launch
                onFinished(item)
            }
        }
    }

    private fun onFinished(item: com.voluene.monobrowser.download.DownloadItem) {
        when (item.status) {
            com.voluene.monobrowser.download.DownloadStatus.DONE -> {
                if (item.isOwn && takePdfTap(downloads.sourceUrl(item.id)) && open(item.id)) return
                core.showMessage(core.str(R.string.download_complete, item.title), core.str(R.string.message_open)) {
                    if (!open(item.id)) core.toast(R.string.download_failed)
                }
            }
            com.voluene.monobrowser.download.DownloadStatus.FAILED -> {
                if (item.isOwn) downloads.sourceUrl(item.id)?.let(pdfTaps::remove)
                core.showMessage(core.str(R.string.download_failed))
            }
            else -> Unit
        }
    }

    private fun open(id: Long): Boolean {
        val intent = downloads.viewIntent(id) ?: return false
        return runCatching { core.app.startActivity(intent) }.isSuccess
    }

    /** PDF links tapped a moment ago: they open by themselves once they are here. */
    private class PdfTap(val tabId: Long, val at: Long)
    private val pdfTaps = HashMap<String, PdfTap>()

    private fun addPdfTap(url: String, tabId: Long) {
        val tap = PdfTap(tabId, android.os.SystemClock.elapsedRealtime())
        pdfTaps[url] = tap
        core.scope.launch {
            kotlinx.coroutines.delay(PDF_TAP_MS)
            if (pdfTaps[url] === tap) pdfTaps.remove(url)
        }
    }

    /** True when the PDF from [url] should open now: tapped shortly ago and that page is still in front. */
    private fun takePdfTap(url: String?): Boolean {
        val tap = pdfTaps.remove(url ?: return false) ?: return false
        val inFront = (core.host as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState == androidx.lifecycle.Lifecycle.State.RESUMED
        return inFront && core.activeTabId.value == tap.tabId && android.os.SystemClock.elapsedRealtime() - tap.at < PDF_TAP_MS
    }

    init {
        ContextCompat.registerReceiver(
            core.app, receiver, android.content.IntentFilter(android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED, // sent by the system's download provider
        )
        (core.app as? com.voluene.monobrowser.MonoApp)?.let { app ->
            core.scope.launch {
                val engine = withContext(Dispatchers.IO) { app.downloadEngine } ?: return@launch
                engine.finished.collect(::onFinished)
            }
        }
    }

    private val names = DownloadNames()

    /** `download` attributes noted in each WebView. */
    private val hints = java.util.WeakHashMap<WebView, DownloadHints>()

    /** The download bridge of a new WebView and the script that reports link names through it. */
    fun wire(tabId: Long, webView: WebView) {
        val bridge = BlobBridge(tabId)
        webView.addJavascriptInterface(bridge, BlobDownload.BRIDGE)
        hints[webView] = bridge.hints
        if (WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching { WebViewCompat.addDocumentStartJavaScript(webView, DownloadNameScript.script, setOf("*")) }
        }
    }

    fun close() {
        runCatching { core.app.unregisterReceiver(receiver) }
    }

    fun startDownload(tabId: Long, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        // Asked now: the tab may be closed by the time the permission prompts below are answered.
        val private = core.tab(tabId)?.isPrivate != false
        val webView = core.webViews[tabId]
        val hint = webView?.let { hints[it] }?.take(url)
        val dataName = BlobDownload.fileNameFromDisposition(contentDisposition) ?: hint
        when {
            url.startsWith("data:", ignoreCase = true) -> withStoragePermission {
                core.scope.launch {
                    val name = withContext(Dispatchers.IO) { downloads.saveDataUrl(url, dataName) }
                    if (name != null) core.toast(R.string.download_saved, name) else core.toast(R.string.download_failed)
                }
            }
            url.startsWith("blob:", ignoreCase = true) -> startBlobDownload(tabId, url, dataName)
            UrlUtils.isHttpUrl(url) -> {
                val referer = webView?.url
                val jar = cookieJar(tabId)
                val profile = if (private) null else profileName(webView)
                val own = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q // the engine's, else the system's DownloadManager
                withStoragePermission { withNotificationPermission {
                    // The WebView is asked here, the rest (the system's download provider, our list of ids) is disk work.
                    val cookies = jar.getCookie(url)
                    // A file the server ("attachment") or the link (`download`) wants saved is only downloaded. Only our own downloads open by themselves.
                    if (own && hint == null &&
                        PdfLayout.isPdf(names.resolve(url, contentDisposition, hint, mimeType).name, mimeType) &&
                        contentDisposition?.trim()?.startsWith("attachment", ignoreCase = true) != true
                    ) addPdfTap(url, tabId)
                    core.scope.launch {
                        val started = withContext(Dispatchers.IO) {
                            runCatching {
                                downloads.enqueue(url, userAgent, contentDisposition, mimeType, cookies, referer, private, hint, profile) { jar.getCookie(it) }
                            }
                        }
                        started.onSuccess { (id, name) ->
                            core.toast(R.string.download_started, name)
                            com.voluene.monobrowser.download.DownloadProgressService.start(core.app, own = id < 0)
                        }.onFailure {
                            pdfTaps.remove(url)
                            core.toast(R.string.download_failed)
                        }
                    }
                } }
            }
            else -> core.toast(R.string.download_failed)
        }
    }

    private fun profileName(webView: WebView?): String =
        webView?.takeIf { WebViewSupport.has(WebViewFeature.MULTI_PROFILE) }
            ?.let { runCatching { WebViewCompat.getProfile(it).name }.getOrNull() } ?: DownloadEngine.DEFAULT_PROFILE

    /**
     * Android 13+: asks once for notifications, so the download progress (notification, Now Bar) can be shown;
     * [then] runs whatever the answer (without it the system's download notification shows the progress).
     */
    fun withNotificationPermission(then: () -> Unit) {
        val app = core.app
        if (android.os.Build.VERSION.SDK_INT < 33 ||
            androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return then()
        val host = core.host ?: return then()
        host.requestPermissions(listOf(android.Manifest.permission.POST_NOTIFICATIONS)) { then() }
    }

    /** One-time tokens of `blob:` downloads in flight (main thread only). */
    private class PendingBlob(val tabId: Long, val name: String?)
    private val pendingBlobs = HashMap<String, PendingBlob>()

    /** Asks the page to read the blob and send it back through [BlobBridge]. */
    private fun startBlobDownload(tabId: Long, url: String, name: String?) {
        val webView = core.webViews[tabId] ?: return core.toast(R.string.download_failed)
        val token = UUID.randomUUID().toString()
        pendingBlobs[token] = PendingBlob(tabId, name)
        webView.evaluateJavascript(BlobDownload.script(url, token), null)
    }

    private fun onBlobData(tabId: Long, token: String, dataUrl: String) {
        val pending = pendingBlobs[token]?.takeIf { it.tabId == tabId } ?: return
        pendingBlobs.remove(token)
        withStoragePermission {
            core.scope.launch {
                val name = withContext(Dispatchers.IO) { downloads.saveDataUrl(dataUrl, pending.name) }
                if (name != null) core.toast(R.string.download_saved, name) else core.toast(R.string.download_failed)
            }
        }
    }

    private fun onBlobFailed(tabId: Long, token: String, reason: String) {
        if (pendingBlobs[token]?.tabId != tabId) return
        pendingBlobs.remove(token)
        core.toast(if (reason == "size") R.string.download_too_large else R.string.download_failed)
    }

    /**
     * The `window` object a page hands the contents of `blob:` downloads to (see [BlobDownload.script]) and the names of
     * clicked `download` links (see [DownloadNameScript]); one per WebView. Calls arrive on a WebView thread and are handed to the main thread.
     */
    inner class BlobBridge(private val tabId: Long) {
        private val main = Handler(Looper.getMainLooper())
        val hints = DownloadHints()

        /** Kept right away: the download it names starts after the click returns. */
        @JavascriptInterface
        fun name(url: String, name: String) = hints.put(url, name)

        @JavascriptInterface
        fun deliver(token: String, dataUrl: String, @Suppress("UNUSED_PARAMETER") mimeType: String) {
            main.post { onBlobData(tabId, token, dataUrl) }
        }

        @JavascriptInterface
        fun fail(token: String, reason: String) {
            main.post { onBlobFailed(tabId, token, reason) }
        }
    }

    /** Public Downloads needs a storage permission only before Android 10. */
    private fun withStoragePermission(action: () -> Unit) {
        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
        val activityHost = core.host
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || core.isGranted(permission) || activityHost == null) {
            action()
        } else {
            activityHost.requestPermissions(listOf(permission)) { if (it[permission] == true) action() else core.toast(R.string.download_failed) }
        }
    }

    /** Downloads the last process was cut off in go on (once the screen is there: the service needs the app in front). */
    fun resumeInterrupted() {
        core.scope.launch {
            kotlinx.coroutines.delay(RESUME_DELAY_MS) // the page in front loads first
            if (withContext(Dispatchers.IO) { downloads.resumeInterrupted() }) com.voluene.monobrowser.download.DownloadProgressService.start(core.app, own = true)
        }
    }

    /** The cookie store of the tab's profile (asked for on the main thread, usable from any). */
    private fun cookieJar(tabId: Long): CookieManager {
        val webView = core.webViews[tabId]
        return if (webView != null && WebViewSupport.has(WebViewFeature.MULTI_PROFILE)) {
            WebViewCompat.getProfile(webView).cookieManager
        } else {
            CookieManager.getInstance()
        }
    }

    /**
     * "Save image": a web image goes through the download pipeline (with the tab's cookies and referer,
     * like a link download), a `data:` image is written to Downloads directly, a `blob:` one is read from the page.
     */
    fun saveImage(tabId: Long, src: String) {
        if (!LinkActions.isSavableImage(src)) return core.toast(R.string.download_failed)
        // Only that it is a picture is known; the server's answer names the type.
        val mime = if (UrlUtils.isHttpUrl(src)) "image/*" else null
        startDownload(tabId, src, core.webViews[tabId]?.settings?.userAgentString, null, mime)
    }

    private companion object {
        const val PDF_TAP_MS = 20_000L
        const val RESUME_DELAY_MS = 2_000L
    }
}

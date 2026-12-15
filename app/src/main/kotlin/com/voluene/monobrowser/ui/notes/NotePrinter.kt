package com.voluene.monobrowser.ui.notes

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * A note as PDF: the exported HTML is loaded into a throw-away WebView and handed to the system print dialog ("Save as
 * PDF"). The WebView is destroyed when the print system is done with it, when anything fails, when the page does not
 * load within [LOAD_TIMEOUT_MS] and when the Activity goes away. Nothing static refers to it: while it loads, the
 * pending timeout and the Activity's lifecycle hold it.
 */
internal object NotePrinter {
    const val LOAD_TIMEOUT_MS = 20_000L

    /** Main thread. [onFailed] is called (once) when printing turns out to be unavailable, now or later. */
    fun print(context: Context, jobName: String, html: String, onFailed: () -> Unit) {
        val printManager = context.getSystemService(PrintManager::class.java)
        val web = if (printManager == null) null else runCatching { WebView(context) }.getOrNull()
        if (printManager == null || web == null) { onFailed(); return }
        val owner = generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<LifecycleOwner>().firstOrNull()
        Job(web, owner, printManager, jobName, onFailed).load(html)
    }

    private class Job(
        private val web: WebView,
        private val owner: LifecycleOwner?,
        private val printManager: PrintManager,
        private val jobName: String,
        private val onFailed: () -> Unit,
    ) : DefaultLifecycleObserver {
        private val handler = Handler(Looper.getMainLooper())
        private val timeout = Runnable { fail() }
        private var started = false
        private var destroyed = false

        @SuppressLint("SetJavaScriptEnabled")
        fun load(html: String) {
            runCatching {
                owner?.lifecycle?.addObserver(this)
                if (destroyed) return // the Activity was already gone
                web.settings.javaScriptEnabled = false
                web.settings.blockNetworkLoads = true
                web.settings.allowFileAccess = false
                web.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) = startPrinting()

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) handler.post { fail() }
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        handler.post { fail() }
                        return true
                    }
                }
                handler.postDelayed(timeout, LOAD_TIMEOUT_MS)
                web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }.onFailure { fail() }
        }

        private fun startPrinting() {
            if (started || destroyed) return
            started = true
            handler.removeCallbacks(timeout)
            runCatching {
                val adapter = ReleasingAdapter(web.createPrintDocumentAdapter(jobName)) { handler.post { destroy() } }
                printManager.print(jobName, adapter, PrintAttributes.Builder().build())
            }.onFailure { handler.post { fail() } }
        }

        private fun fail() {
            if (destroyed) return
            destroy()
            onFailed()
        }

        private fun destroy() {
            if (destroyed) return
            destroyed = true
            handler.removeCallbacks(timeout)
            owner?.lifecycle?.removeObserver(this)
            runCatching { web.destroy() }
        }

        override fun onDestroy(owner: LifecycleOwner) = destroy()
    }

    /** [inner], plus [onDone] once the print system has finished with it (saved, printed or cancelled). */
    private class ReleasingAdapter(private val inner: PrintDocumentAdapter, private val onDone: () -> Unit) : PrintDocumentAdapter() {
        override fun onStart() = inner.onStart()

        override fun onLayout(
            oldAttributes: PrintAttributes?, newAttributes: PrintAttributes, cancellationSignal: CancellationSignal?,
            callback: LayoutResultCallback, extras: Bundle?,
        ) = inner.onLayout(oldAttributes, newAttributes, cancellationSignal, callback, extras)

        override fun onWrite(
            pages: Array<out PageRange>, destination: ParcelFileDescriptor, cancellationSignal: CancellationSignal?,
            callback: WriteResultCallback,
        ) = inner.onWrite(pages, destination, cancellationSignal, callback)

        override fun onFinish() {
            inner.onFinish()
            onDone()
        }
    }
}

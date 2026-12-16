package com.voluene.monobrowser.ui.reader

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.PageThemeContext
import com.voluene.monobrowser.reader.OfflineFiles
import com.voluene.monobrowser.reader.SavedArticleInfo
import com.voluene.monobrowser.ui.common.HairLine
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.ScreenScaffold
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * The saved copy of a page (a web archive), in a WebView of its own that exists only while this screen is open. The
 * browsing WebViews of the tabs never get file access; see [savedCopyWebView] for what this one may do.
 */
@Composable
fun SavedCopyScreen(
    item: SavedArticleInfo,
    file: File,
    textZoom: Int,
    /** Gives the viewer the page appearance of the live page (see [PageThemeContext]). */
    applyPageTheme: (WebView, PageThemeContext) -> Unit,
    onOpenLive: (String) -> Unit,
    onClose: () -> Unit,
) {
    val fg = MaterialTheme.colorScheme.onBackground
    val openLive = rememberUpdatedState(onOpenLive)
    val close = rememberUpdatedState(onClose)
    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(file.lastModified()))
    ScreenScaffold(item.title.ifBlank { item.url }, onClose) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.offline_banner, date), color = fg.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.weight(1f).padding(end = 12.dp))
            MonoButton(stringResource(R.string.offline_load_live), { openLive.value(item.url) })
        }
        HairLine()
        key(file.path) {
            AndroidView(
                factory = { context ->
                    // Without a working system WebView there is nothing to show it in: close instead of crashing.
                    runCatching<View> {
                        val pageContext = PageThemeContext(context.applicationContext, context.findActivity())
                        savedCopyWebView(pageContext, file, textZoom, { applyPageTheme(it, pageContext) }, { openLive.value(it) }, { close.value() })
                    }.getOrElse { View(context).apply { post { close.value() } } }
                },
                // Settings or the system theme changed while the copy is open.
                update = { view -> (view as? WebView)?.let { web -> (web.context as? PageThemeContext)?.let { applyPageTheme(web, it) } } },
                onRelease = { (it as? WebView)?.destroy() },
                modifier = Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(),
            )
        }
    }
}

/**
 * Loads [file] from a file:// address. File access is what that needs, and only this throwaway view has it. It is safe
 * to give: the view shows nothing but the archive (every navigation is refused; a tapped link opens in a tab instead),
 * scripts are off, so the archived page has no code that could read a file or reach an app bridge (none is added), file
 * pages may not read other files, and the network is blocked.
 *
 * Markup alone (an iframe or image with a file:// address) does not reach the app's files either: Chromium renders an
 * archive from its own parts only and refuses a file:// subresource the archive does not hold. As a second barrier every
 * request but the archive and embedded data is answered empty ([OfflineFiles.viewerMayLoad]). Loading through a
 * content:// provider with file access off was not chosen: it depends on the WebView taking the provider's MIME type for
 * an archive, while the file:// address renders by its extension.
 */
@SuppressLint("SetJavaScriptEnabled")
private fun savedCopyWebView(
    context: Context,
    file: File,
    textZoom: Int,
    applyTheme: (WebView) -> Unit,
    onLink: (String) -> Unit,
    onDead: () -> Unit,
): WebView {
    val address = Uri.fromFile(file).toString()
    return WebView(context).apply {
        settings.apply {
            javaScriptEnabled = false
            allowFileAccess = true
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            blockNetworkLoads = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            this.textZoom = textZoom
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (request.isForMainFrame && request.hasGesture() && (url.scheme == "https" || url.scheme == "http")) onLink(url.toString())
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                return if (OfflineFiles.viewerMayLoad(request.url.toString(), address)) {
                    null
                } else {
                    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                onDead()
                return true
            }
        }
        applyTheme(this) // before loading: the copy is dark or light from its first paint
        loadUrl(address)
    }
}

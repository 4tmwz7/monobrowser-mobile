package com.voluene.monobrowser.browser

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import com.voluene.monobrowser.adblock.HostUtils
import com.voluene.monobrowser.settings.DataSaver
import com.voluene.monobrowser.settings.DataSaverMode
import com.voluene.monobrowser.settings.DefaultNetworkState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The data saver on the live WebViews: follows the default network and the setting, and while it is on keeps pages from
 * fetching images and from starting video by themselves. "Load images" lifts the image block for one tab on one site.
 * Main thread only.
 */
internal class DataSaverController(private val core: TabCore, private val commands: TabCommands) {
    private val connectivity = core.app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val network = DefaultNetworkState<Network>()

    private val _active = MutableStateFlow(false)
    /** The data saver applies now (setting and network). */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _allowed = MutableStateFlow<Map<Long, String>>(emptyMap())
    /** Tab id -> the site the user loaded images on. */
    val allowed: StateFlow<Map<Long, String>> = _allowed.asStateFlow()

    /** The autoplay guard of each WebView that has it (see [DataSaver.AUTOPLAY_GUARD]). */
    private val guards = mutableMapOf<WebView, ScriptHandler>()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            this@DataSaverController.network.onNetwork(network)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            this@DataSaverController.network.onNetwork(network, isMobile(networkCapabilities))
            refresh()
        }

        override fun onLost(network: Network) {
            this@DataSaverController.network.onLost(network)
            refresh()
        }
    }
    private var registered = false

    init {
        // Read once here: the first page may load before the callback reports.
        val current = runCatching { connectivity?.activeNetwork }.getOrNull()
        network.onNetwork(current, isMobile(runCatching { connectivity?.getNetworkCapabilities(current) }.getOrNull()))
        _active.value = DataSaver.isActive(core.settings.dataSaver, network.mobileData)
        registered = runCatching { connectivity?.registerDefaultNetworkCallback(callback, core.mainHandler) != null }.getOrDefault(false)
    }

    private fun isMobile(capabilities: NetworkCapabilities?): Boolean = capabilities != null && DataSaver.isMobileData(
        cellular = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
        wifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
        notMetered = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
    )

    /** The network or the setting changed: every live page follows. */
    fun refresh() {
        // Turned off and on again: earlier "Load images" answers are forgotten.
        if (core.settings.dataSaver == DataSaverMode.OFF) _allowed.value = emptyMap()
        val now = DataSaver.isActive(core.settings.dataSaver, network.mobileData)
        if (_active.value == now) return
        _active.value = now
        core.webViews.keys.toList().forEach { apply(it) }
    }

    private fun siteOf(url: String?): String = DataSaver.site(HostUtils.hostOfUrl(url.orEmpty()))

    fun blocksImages(tabId: Long, url: String?): Boolean = DataSaver.blocksImages(_active.value, _allowed.value[tabId], siteOf(url))

    /** Sets the tab's WebView up for [url] (the page it shows or is about to load; default: the tab's). */
    fun apply(tabId: Long, url: String? = null) {
        val webView = core.webViews[tabId] ?: return
        apply(tabId, webView, url)
    }

    fun apply(tabId: Long, webView: WebView, url: String? = null) {
        val blocked = blocksImages(tabId, url ?: core.tab(tabId)?.url)
        webView.settings.apply {
            // Network images only: what is cached or inline costs nothing. Unblocking loads the missing ones.
            if (blockNetworkImage != blocked) blockNetworkImage = blocked
            // The WebView's default already, and nothing in the app turns it off; kept true while saving data.
            if (_active.value) mediaPlaybackRequiresUserGesture = true
        }
        syncGuard(webView)
    }

    /** Adds or removes the guard; a change reaches the documents loaded from now on. */
    private fun syncGuard(webView: WebView) {
        if (!_active.value) {
            guards.remove(webView)?.let { runCatching { it.remove() } }
        } else if (webView !in guards && core.documentStartScripts) {
            runCatching { WebViewCompat.addDocumentStartJavaScript(webView, DataSaver.AUTOPLAY_GUARD, setOf("*")) }
                .getOrNull()?.let { guards[webView] = it }
        }
    }

    fun forgetWebView(webView: WebView) {
        guards.remove(webView)
    }

    /** "Load images": allows them for this tab on the site it shows, and reloads. */
    fun loadImages(tabId: Long) {
        val tab = core.tab(tabId) ?: return
        _allowed.update { it + (tabId to siteOf(core.errorUrls[tabId] ?: tab.url)) }
        apply(tabId)
        commands.reload(tabId)
    }

    fun close() {
        if (registered) runCatching { connectivity?.unregisterNetworkCallback(callback) }
        registered = false
    }
}

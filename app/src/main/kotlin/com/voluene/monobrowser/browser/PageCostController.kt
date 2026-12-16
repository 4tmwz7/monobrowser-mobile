package com.voluene.monobrowser.browser

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Process
import android.os.SystemClock
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.R
import com.voluene.monobrowser.adblock.HostUtils
import com.voluene.monobrowser.cost.AppTotals
import com.voluene.monobrowser.cost.CostCounters
import com.voluene.monobrowser.cost.CostModel
import com.voluene.monobrowser.cost.CostScript
import com.voluene.monobrowser.cost.CostSnapshot
import com.voluene.monobrowser.cost.PageReport
import com.voluene.monobrowser.cost.SiteCostOps
import com.voluene.monobrowser.cost.SiteCostPanel
import com.voluene.monobrowser.cost.SiteCostStore
import com.voluene.monobrowser.cost.SiteTotal
import com.voluene.monobrowser.cost.TabMeter
import com.voluene.monobrowser.cost.ThrottleDecision
import com.voluene.monobrowser.cost.ThrottleInput
import com.voluene.monobrowser.cost.ThrottlePolicy
import com.voluene.monobrowser.util.UrlUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** What the cost controller asks of the facade: what is on screen and what plays. */
internal interface PageCostHost {
    /** Tabs on screen: the active one and, in a shown split, the other pane. Never slowed down. */
    val visibleTabIds: Set<Long>
    val floatingTabId: Long?
    val audibleTabs: Set<Long>
    val appVisible: Boolean

    /** The tab plays media the media controller knows of (notification / floating window). */
    fun keepsPlaying(id: Long): Boolean
}

/**
 * What each tab costs (data, CPU, battery) and the slowdown of greedy background tabs. All WebViews share one renderer
 * process, so Android cannot say what a single tab uses; each page measures itself ([CostScript]) and reports here.
 * The numbers are estimates ([CostModel]); only the app-wide ones in [appTotals] are Android's own.
 *
 * Normal tabs add to the per-site store ([SiteCostStore]); private tabs are measured in memory only (their [TabMeter]
 * dies with the tab) and never reach disk. Slowing a tab down is a number the pages poll in every report
 * ([CostBridge.report] returns it), so it reaches frames too; it never applies to a tab on screen, playing media,
 * pinned / "never sleep" or exempted by the user ([ThrottlePolicy]). Main thread, except the bridge.
 */
internal class PageCostController(
    private val core: TabCore,
    private val store: SiteCostStore,
    private val host: PageCostHost,
) {
    private val meters = java.util.concurrent.ConcurrentHashMap<Long, TabMeter>()

    /** Tabs being slowed down: replaced as a whole on the main thread, read by the bridge on WebView threads. */
    @Volatile private var slow: Set<Long> = emptySet()

    /** Tabs currently visible on screen (or floating), read by the bridge on WebView threads. */
    @Volatile private var visibleTabs: Set<Long> = emptySet()

    /** Document-start script handles per tab (added only when [enabled], removed on toggle/release). */
    private val scripts = HashMap<Long, Pair<WebView, androidx.webkit.ScriptHandler>>()

    /** Tabs the user asked not to slow down (until the app closes). */
    private val exempt = HashSet<Long>()

    /** Tabs slowed while the app was in the background: announced when it comes back. */
    private val notices = LinkedHashSet<Long>()

    @Volatile private var startNetwork: Long? = null
    private var tickJob: kotlinx.coroutines.Job? = null

    /** Passively updated by [networkCallback] so [ingest] never performs ConnectivityManager Binder IPC on main. */
    @Volatile private var onCellular = false
    private val networkLock = Any()
    private var closed = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile private var capacityAt = Long.MIN_VALUE
    @Volatile private var capacity = CostModel.DEFAULT_CAPACITY_MAH
    private val capacityRefreshing = AtomicBoolean(false)

    /** Serialized background dispatcher so async WebMessage reports parse off the UI thread in arrival order. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val parseDispatcher = kotlinx.coroutines.Dispatchers.Default.limitedParallelism(1)

    init {
        core.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            startNetwork = networkNow()
            refreshCapacity()
            registerNetworkObserver()
        }
        startTicker()
    }

    private fun registerNetworkObserver() {
        val cm = core.app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { onCellular = isCellularCaps(cm.getNetworkCapabilities(cm.activeNetwork)) }
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                onCellular = isCellularCaps(networkCapabilities)
            }

            override fun onLost(network: Network) {
                onCellular = false
            }
        }
        synchronized(networkLock) {
            if (closed) return
            if (runCatching { cm.registerDefaultNetworkCallback(cb) }.isSuccess) networkCallback = cb
        }
    }

    private fun isCellularCaps(caps: NetworkCapabilities?): Boolean =
        caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)

    fun close() {
        stopTicker()
        val cb = synchronized(networkLock) {
            closed = true
            networkCallback.also { networkCallback = null }
        }
        if (cb != null) {
            runCatching {
                val cm = core.app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(cb)
            }
        }
    }

    private fun startTicker() {
        if (tickJob?.isActive == true) return
        tickJob = core.scope.launch {
            while (isActive) {
                delay(TICK_MS)
                tick()
            }
        }
    }

    private fun stopTicker() {
        tickJob?.cancel()
        tickJob = null
    }

    private val enabled: Boolean get() = core.settings.pageCostEnabled

    // --- Wiring ---

    /** A WebView was made: its pages report through an async WebMessageListener (or the legacy bridge); the document-start script is added only while enabled. */
    fun wire(tabId: Long, webView: WebView) {
        val wiredAsync = WebViewSupport.has(WebViewFeature.WEB_MESSAGE_LISTENER) && runCatching {
            WebViewCompat.addWebMessageListener(webView, CostScript.MSG_BRIDGE, setOf("*")) { _, message, _, _, replyProxy ->
                val code = handleAsyncReport(tabId, message.data)
                runCatching { replyProxy.postMessage(code.toString()) }
            }
        }.isSuccess
        if (!wiredAsync) {
            webView.addJavascriptInterface(CostBridge(tabId), CostScript.BRIDGE)
        }
        syncScript(tabId, webView)
    }

    private fun handleAsyncReport(tabId: Long, json: String?): Int {
        if (!enabled) return -1
        if (json != null) {
            val at = SystemClock.elapsedRealtime()
            core.scope.launch(parseDispatcher) {
                PageReport.parse(json)?.let { report ->
                    core.mainHandler.post { ingest(tabId, report, at) }
                }
            }
        }
        val slowMs = if (tabId in slow) ThrottlePolicy.SLOW_INTERVAL_MS else 0
        val bg = if (tabId !in visibleTabs) 1 else 0
        return (slowMs shl 1) or bg
    }

    private fun syncScript(tabId: Long, webView: WebView) {
        if (!core.documentStartScripts) return
        val existing = scripts[tabId]
        if (!enabled) {
            if (existing != null) {
                scripts.remove(tabId)
                if (existing.first === webView) runCatching { existing.second.remove() }
            }
            return
        }
        if (existing != null && existing.first === webView) return
        if (existing != null) scripts.remove(tabId)
        runCatching { WebViewCompat.addDocumentStartJavaScript(webView, CostScript.SOURCE, setOf("*")) }
            .getOrNull()?.let { scripts[tabId] = webView to it }
    }

    /** Called when `pageCostEnabled` changes: installs or removes document-start scripts on live WebViews. */
    fun onEnabledChanged() {
        core.webViews.forEach { (id, web) -> syncScript(id, web) }
        if (!enabled && slow.isNotEmpty()) slow.toList().forEach(::release)
    }

    /** Drops any script reference pointing at a destroyed WebView. */
    fun forgetWebView(webView: WebView) {
        scripts.entries.removeAll { it.value.first === webView }
    }

    /** Without document-start scripts the script goes in once the page has loaded (it is idempotent, observers are buffered). */
    fun injectFallback(tabId: Long) {
        if (core.documentStartScripts || !enabled) return
        core.webViews[tabId]?.let { runCatching { it.evaluateJavascript(CostScript.SOURCE, null) } }
    }

    /**
     * The page's side of the bridge; its methods run on a WebView thread, so they only parse and hand over.
     * Returns -1 when disabled (stops page ticker); otherwise `(slowMs shl 1) or (if (background) 1 else 0)`.
     */
    inner class CostBridge(private val tabId: Long) {
        @JavascriptInterface
        fun report(json: String?): Int {
            if (!enabled) return -1
            if (json == null) return 0
            PageReport.parse(json)?.let { report ->
                val at = SystemClock.elapsedRealtime()
                core.mainHandler.post { ingest(tabId, report, at) }
            }
            val slowMs = if (tabId in slow) ThrottlePolicy.SLOW_INTERVAL_MS else 0
            val bg = if (tabId !in visibleTabs) 1 else 0
            return (slowMs shl 1) or bg
        }
    }

    // --- Measuring ---

    private fun ingest(id: Long, report: PageReport, at: Long) {
        if (!enabled) return
        val tab = core.tab(id) ?: return
        if (core.webViews[id] == null) return // released meanwhile
        val meter = meters.getOrPut(id) { TabMeter(tab.isPrivate) }
        val background = !host.appVisible || (id !in host.visibleTabIds && id != host.floatingTabId)
        val change = meter.ingest(report, at, onCellular, id in host.audibleTabs, background = background) ?: return
        if (!meter.isPrivate && !change.delta.isEmpty) {
            val fromReport = HostUtils.normalizeHost(change.host)?.takeIf { SiteCostOps.isValidHost(it) }
            val fromTab = tab.url.takeIf { UrlUtils.isHttpUrl(it) }?.let { HostUtils.normalizeHost(it) }?.takeIf { SiteCostOps.isValidHost(it) }
            val site = fromReport ?: fromTab
            if (site != null) store.add(site, change.delta)
        }
        if (report.top == 1) evaluate(id, tab, meter, at)
    }

    // --- Slowing down ---

    private val throttleOn: Boolean get() = core.settings.let { it.pageCostEnabled && it.throttleBackgroundTabs }

    private fun evaluate(id: Long, tab: Tab, meter: TabMeter, now: Long) {
        val input = ThrottleInput(
            background = id !in host.visibleTabIds && id != host.floatingTabId,
            hiddenBusy = meter.hiddenBusy,
            hiddenWakesPerSec = meter.hiddenWakesPerSec,
            hiddenObservedMs = meter.hiddenObservedMs,
            playingMedia = id in host.audibleTabs || host.keepsPlaying(id) || meter.mediaPlaying(now),
            keepAlive = tab.neverSleep || tab.pinned,
            exempt = id in exempt || !throttleOn,
            slowed = id in slow,
        )
        when (ThrottlePolicy.decide(input)) {
            ThrottleDecision.SLOW -> slowDown(id, tab)
            ThrottleDecision.RELEASE -> release(id)
            ThrottleDecision.KEEP -> Unit
        }
    }

    private fun slowDown(id: Long, tab: Tab) {
        slow = slow + id
        if (host.appVisible) announce(listOf(id)) else notices += id
    }

    /** "X was slowed down to save battery" in the message bar, with an action to undo it; a private tab is not named. */
    private fun announce(ids: List<Long>) {
        val tabs = ids.mapNotNull { core.tab(it) }
        val first = tabs.firstOrNull() ?: return
        if (tabs.size > 1) {
            core.showMessage(core.str(R.string.cost_slowed_many, tabs.size))
            return
        }
        val name = if (first.isPrivate) core.str(R.string.cost_slowed_private_name) else first.title.ifBlank { HostUtils.hostOfUrl(first.url) ?: first.url }
        core.showMessage(core.str(R.string.cost_slowed, name.take(60)), core.str(R.string.cost_slowed_undo)) {
            exempt += first.id
            release(first.id)
        }
    }

    private fun release(id: Long) {
        if (id !in slow) return
        slow = slow - id
        notices -= id
        // The main frame at once; frames and the rest follow with their next report (which a tab coming to the screen triggers).
        core.webViews[id]?.let { runCatching { it.evaluateJavascript(RELEASE_JS, null) } }
    }

    /** The tabs on screen changed: what is shown is no longer slowed, and what is learned about hidden time starts afresh. */
    fun onVisibilityChanged() {
        val shown = if (host.appVisible) host.visibleTabIds + listOfNotNull(host.floatingTabId) else emptySet()
        visibleTabs = shown
        shown.forEach { id ->
            meters[id]?.shown()
            release(id)
        }
    }

    fun onAppVisible(visible: Boolean) {
        visibleTabs = if (visible) host.visibleTabIds + listOfNotNull(host.floatingTabId) else emptySet()
        if (visible) startTicker() else stopTicker()
        if (!visible || notices.isEmpty()) return
        val ids = notices.filter { it in slow }
        notices.clear()
        if (ids.isNotEmpty()) announce(ids)
    }

    /** The WebView of [id] goes away (sleep, rebuild): its documents are over; the totals stay. */
    fun onReleasing(id: Long) {
        meters[id]?.released()
        scripts.remove(id)
        slow = slow - id
        notices -= id
    }

    fun forgetTab(id: Long) {
        meters.remove(id)
        scripts.remove(id)
        exempt -= id
        notices -= id
        slow = slow - id
    }

    private fun tick() {
        if (meters.isEmpty() && slow.isEmpty()) return
        meters.keys.filter { core.tab(it) == null }.forEach(::forgetTab)
        if (slow.isNotEmpty()) {
            if (!throttleOn) slow.toList().forEach(::release) else onVisibilityChanged()
        }
    }

    // --- What the screens ask ---

    /** The tabs' costs now. */
    fun snapshot(): CostSnapshot = CostSnapshot(
        tabs = meters.mapNotNull { (id, meter) -> if (meter.totals.isEmpty) null else id to meter.view(id in slow) }.toMap(),
        capacityMah = capacityMah(),
    )

    fun topSites(spanDays: Int, limit: Int): List<SiteTotal> = store.top(spanDays, limit)

    /** The cost of a tab's page and its site today, for the Site information sheet. */
    fun panel(tabId: Long): SiteCostPanel {
        val tab = core.tab(tabId)
        val view = meters[tabId]?.takeIf { !it.totals.isEmpty }?.view(tabId in slow)
        val site = if (tab == null || tab.isPrivate) null else HostUtils.normalizeHost(tab.url)?.let { store.siteTotal(it, 1) }
        return SiteCostPanel(view, site, capacityMah())
    }

    /** Real numbers of the whole app (Android's own counters), against which the per-tab estimates can be judged. */
    fun appTotals(): AppTotals {
        val now = networkNow()
        val start = startNetwork ?: now?.also { startNetwork = it }
        val network = if (now != null && start != null) (now - start).coerceAtLeast(0) else null
        return AppTotals(network, Process.getElapsedCpuTime())
    }

    /** Settings -> reset: the saved per-site numbers and the tabs' totals go. */
    fun reset() {
        store.reset()
        meters.values.forEach { it.resetTotals() }
    }

    private fun networkNow(): Long? {
        val uid = Process.myUid()
        val rx = TrafficStats.getUidRxBytes(uid)
        val tx = TrafficStats.getUidTxBytes(uid)
        return if (rx < 0 || tx < 0) null else rx + tx
    }

    /** The battery's size from the charge counter and level (no permission needed), refreshed off the main thread. */
    private fun capacityMah(): Double {
        val now = SystemClock.elapsedRealtime()
        if ((capacityAt == Long.MIN_VALUE || now - capacityAt > CAPACITY_CACHE_MS) && capacityRefreshing.compareAndSet(false, true)) {
            core.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                try { refreshCapacity() } finally { capacityRefreshing.set(false) }
            }
        }
        return capacity
    }

    private fun refreshCapacity() {
        capacityAt = SystemClock.elapsedRealtime()
        runCatching {
            val bm = core.app.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            capacity = CostModel.capacityMah(
                bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER), bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            )
        }
    }

    private companion object {
        const val TICK_MS = 5_000L
        const val CAPACITY_CACHE_MS = 300_000L
        const val RELEASE_JS = "window.__monoSlow&&window.__monoSlow(0)"
    }
}

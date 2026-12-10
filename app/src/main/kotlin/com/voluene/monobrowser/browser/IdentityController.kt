package com.voluene.monobrowser.browser

import android.webkit.WebBackForwardList
import android.webkit.WebView
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.settings.AppSettings

/** What [IdentityController] asks of the facade. */
internal interface IdentityHost {
    val visibleTabIds: Set<Long>

    /** Everything that must be ready before [url] is loaded in the tab's WebView: page theme, fingerprint script. */
    fun prepareLoad(tabId: Long, url: String)

    /** A Glance that went to another identity starts again from [url] (a Glance has no history to keep). */
    fun reopenGlance(url: String, sourceTabId: Long)
    fun closeGlance()
    fun schedulePersist()
    fun updateSettings(transform: (AppSettings) -> AppSettings)
}

/** What the site information sheet shows of a tab's identity. */
data class IdentityInfo(
    /** The site of the page (registrable domain). */
    val site: String,
    /** The identity it belongs to (its group's canonical site, else the site itself). */
    val identity: String,
    /** The sites sharing the identity (just [site] for a lone one). */
    val members: List<String>,
)

/**
 * Separate identity per site. With the setting on, a normal tab's WebView runs on a profile of its own for the identity
 * of the page ([SiteKey], [IdentityGroups]): cookies, localStorage, IndexedDB and the cache are not shared with other
 * sites. A profile can only be chosen before a WebView's first call, so a top-level navigation to a page of another
 * identity replaces the tab's WebView with one on the right profile ([IdentityPolicy]); same-identity navigations never do.
 *
 * Back / forward across such a swap: the tab keeps a chain of segments ([TabSegments]) - the pages of one identity
 * each. When the tab leaves a segment, its WebView state ([WebViewState]) is kept in memory with the page it showed;
 * back from the first page of the live WebView restores the nearest back segment into a WebView on its profile, forward
 * from the last page restores a forward segment. The history list shows one entry per stored segment. Segments live as
 * long as the process (a restart restores only the live segment from the tab's state blob).
 *
 * Also the life cycle of the profiles ([IdentityStore], LRU pruning), clearing their data, and the profile a new
 * WebView is made on ([profileFor]). Private tabs never swap (one private profile). Main thread only.
 */
internal class IdentityController(
    private val core: TabCore,
    private val pool: WebViewPool,
    private val commands: TabCommands,
    private val store: IdentityStore,
    private val host: IdentityHost,
) {
    /** The WebView has profiles at all (without them the feature is off and its setting says why). */
    val supported: Boolean get() = WebViewSupport.has(WebViewFeature.MULTI_PROFILE)

    /** The feature is on and usable. */
    val enabled: Boolean get() = core.settings.siteIsolation && supported

    var resolver: IdentityResolver = IdentityResolver(core.settings.identityLinks)
        private set

    private val segments = HashMap<Long, TabSegments<ByteArray?>>()

    /** The profile a tab's WebView was last made on (kept while it sleeps). Absent = not decided; null value = the default profile. */
    private val tabProfile = HashMap<Long, String?>()

    /** The profile the next WebView of a tab is made on (set right before a swap or a navigation of a tab without a WebView). */
    private data class Hint(val profile: String?)

    private val hints = HashMap<Long, Hint>()

    /** profile -> the identity it was made for (the label in the store). */
    private val labels = HashMap<String, String>()

    /** Tabs a page opened with `window.open`: they keep the opener's profile until their first page has loaded. */
    private val openerBound = HashSet<Long>()

    /** Tabs whose profile could not be made: they stay on the default one. */
    private val broken = HashSet<Long>()

    /** A newer swap request of a tab supersedes older ones still queued. */
    private val swapToken = HashMap<Long, Int>()

    /** Profiles that could not be deleted yet (still in use); tried again at the next pruning. */
    private val pendingDelete = HashSet<String>()

    private val pruneRunnable = Runnable { prune() }

    init {
        pool.profileChooser = ::profileFor
        pool.profileListener = ::onProfileUsed
        // Old profiles go a while after the start (not while the first pages load).
        core.mainHandler.postDelayed(pruneRunnable, PRUNE_DELAY_MS)
    }

    /** Cancels pending startup callbacks when the ViewModel clears. */
    fun close() {
        core.mainHandler.removeCallbacks(pruneRunnable)
    }

    // ---- Which profile a WebView is made on ----

    /** The profile for a new WebView of the normal tab [tab]; null = the default profile. */
    fun profileFor(tab: Tab): String? {
        val hint = hints.remove(tab.id)
        if (!enabled || tab.id in broken) return null
        if (hint != null) return hint.profile
        if (tabProfile.containsKey(tab.id)) return tabProfile[tab.id]
        return derive(tab.url)
    }

    private fun derive(url: String?): String? {
        val identity = resolver.identityOfUrl(url) ?: return null
        return ProfileNames.forIdentity(identity).also { labels[it] = identity }
    }

    private fun onProfileUsed(tab: Tab, profile: String) {
        tabProfile[tab.id] = profile
        touch(profile)
    }

    private fun touch(profile: String) {
        val site = labels[profile] ?: store.data.profiles.firstOrNull { it.name == profile }?.site ?: "?"
        val before = store.data
        val now = System.currentTimeMillis()
        val after = before.touched(profile, site, now)
        if (after !== before) store.update { it.touched(profile, site, now) }
        if (before.profiles.none { it.name == profile }) core.mainHandler.post(::prune) // a new profile may put the count over the limit
    }

    /** A page finished loading in tab [tabId]: its profile counts as used (the store throttles the writes). */
    fun onPageFinished(tabId: Long, url: String) {
        // An empty window is not "loaded": a script usually points it at its page next.
        if (!isBlank(url)) openerBound.remove(tabId)
        val webView = core.webViews[tabId] ?: return
        pool.profileNameOf(webView)?.takeIf(ProfileNames::isSiteProfile)?.let(::touch)
    }

    /** A tab opened by a page (`window.open`, `target=_blank`): its WebView is made on the opener's profile. */
    fun inheritProfile(newTabId: Long, openerTabId: Long, linkOnly: Boolean) {
        val opener = core.webViews[openerTabId] ?: return
        if (core.isPrivate(openerTabId)) return
        hints[newTabId] = Hint(pool.profileNameOf(opener))
        if (!linkOnly) openerBound += newTabId
    }

    /** Typed / app-started navigation in [tabId]: what was ahead in other segments goes, and an opener-bound tab is free. */
    fun onNewNavigation(tabId: Long, typed: Boolean = true) {
        if (typed) openerBound.remove(tabId)
        segments[tabId]?.newNavigationInLive()
    }

    /** A navigation to [url] is about to start in a tab that may have no WebView: its WebView is made on the right profile at once. */
    fun prepare(tabId: Long, url: String) {
        if (!enabled || core.webViews.containsKey(tabId)) return
        val tab = core.tab(tabId) ?: return
        if (tab.isPrivate || tabId in broken || tabId in openerBound) return
        hints[tabId] = Hint(derive(url))
    }

    // ---- Swapping ----

    /**
     * A main-frame load of [url] is about to start in the tab's WebView: when it belongs to another identity the load
     * is cancelled here and the tab's WebView is replaced by one on the right profile, which loads it. True = taken over
     * (the caller must not load it). The swap itself runs a moment later (never inside a WebView callback).
     */
    fun takeOver(
        tabId: Long, webView: WebView, url: String, method: String = "GET", headers: Map<String, String> = emptyMap(),
        fromCallback: Boolean = true,
    ): Boolean {
        if (!enabled || tabId in broken) return false
        val tab = core.tab(tabId) ?: return false
        if (tab.isPrivate) return false
        // A Glance is replaced only when a page of its own moves on (the app's own load of its first URL never is).
        if (core.glance.value?.id == tabId && !fromCallback) return false
        val decision = IdentityPolicy.decide(
            enabled = true, supported = true, isPrivate = false, currentProfile = pool.profileNameOf(webView),
            targetUrl = url, resolver = resolver, method = method, exempt = tabId in openerBound,
        ) as? IdentityDecision.Swap ?: return false
        labels[decision.profile] = decision.identity
        val token = (swapToken[tabId] ?: 0) + 1
        swapToken[tabId] = token
        core.update(tabId) { it.copy(progress = 0) } // the address bar shows the load that is about to begin
        core.mainHandler.post {
            if (swapToken[tabId] != token) return@post
            if (core.glance.value?.id == tabId) host.reopenGlance(url, tabId) else swapTo(tabId, decision, url, headers)
        }
        return true
    }

    private fun swapTo(tabId: Long, decision: IdentityDecision.Swap, url: String, headers: Map<String, String>) {
        val tab = core.tabs.value.firstOrNull { it.id == tabId }
        if (tab == null || tab.isPrivate || !enabled) {
            core.update(tabId) { it.copy(progress = 100) }
            return
        }
        val old = core.webViews[tabId]
        if (old != null) {
            val list = runCatching { old.copyBackForwardList() }.getOrNull()
            val segs = segmentsOf(tabId)
            if (list != null && !isBlank(list.currentItem?.url)) segs.navigatedAway(segmentOf(tabId, old, list), list.currentIndex) else segs.newNavigationInLive()
            pool.detach(tabId)
        }
        hints[tabId] = Hint(decision.profile)
        val fresh = pool.ensureLive(tabId, restore = false)
        if (fresh == null) {
            core.update(tabId) { it.copy(progress = 100) }
            return
        }
        // The provider could not make the profile: this tab stays on the default one (and is not asked to swap again).
        if (pool.profileNameOf(fresh) != decision.profile) broken += tabId
        tabProfile[tabId] = pool.profileNameOf(fresh)
        commands.loadMain(tabId, fresh, url, headers)
        afterReplace(tabId)
    }

    /** The WebView of a tab changed: the screen re-attaches it, the back / forward buttons follow the segments. */
    private fun afterReplace(tabId: Long) {
        pool.bumpGeneration()
        refreshNavState(tabId)
        host.schedulePersist()
    }

    private fun isBlank(url: String?) = url.isNullOrEmpty() || url == "about:blank"

    private fun segmentsOf(tabId: Long) = segments.getOrPut(tabId) { TabSegments() }

    private fun segmentOf(tabId: Long, webView: WebView, list: WebBackForwardList): TabSegments.Segment<ByteArray?> {
        val item = list.currentItem
        return TabSegments.Segment(
            payload = WebViewState.capture(webView),
            profile = pool.profileNameOf(webView),
            url = core.errorUrls[tabId] ?: item?.url.orEmpty(),
            title = item?.title.orEmpty(),
        )
    }

    // ---- Back and forward across segments ----

    /** Back from the first page of the live WebView: the nearest back segment comes back. False when there is none. */
    fun goBack(tabId: Long): Boolean = cross(tabId, back = true, count = 1)

    /** Forward from the last page of the live WebView: the nearest forward segment comes back. False when there is none. */
    fun goForward(tabId: Long): Boolean = cross(tabId, back = false, count = 1)

    /** Back / forward by [count] segments (the history list). */
    fun cross(tabId: Long, back: Boolean, count: Int): Boolean {
        val segs = segments[tabId] ?: return false
        val target = (if (back) segs.peekBack(count) else segs.peekForward(count)) ?: return false
        val old = core.webViews[tabId] ?: return false
        val list = runCatching { old.copyBackForwardList() }.getOrNull() ?: return false
        val current = segmentOf(tabId, old, list)
        pool.detach(tabId)
        hints[tabId] = Hint(target.profile)
        val fresh = pool.ensureLive(tabId, restore = false)
        if (fresh == null) {
            segs.clear()
            core.update(tabId) { it.copy(progress = 100) }
            return false
        }
        // The stored segments follow only now that the WebView exists.
        if (back) segs.crossBack(current, count) else segs.crossForward(current, count)
        tabProfile[tabId] = pool.profileNameOf(fresh)
        host.prepareLoad(tabId, target.url)
        val bytes = target.payload
        if (bytes != null && pool.restoreFrom(tabId, fresh, bytes)) pool.onRestored(tabId, fresh) else commands.loadMain(tabId, fresh, target.url)
        afterReplace(tabId)
        return true
    }

    /**
     * [steps] beyond the live WebView's own list ([localSteps] of them): crosses to the segment that many entries away
     * (the history list shows one entry per segment after the live WebView's own pages).
     */
    fun crossBeyond(tabId: Long, steps: Int, localSteps: Int): Boolean {
        val n = kotlin.math.abs(steps) - localSteps
        return n >= 1 && cross(tabId, back = steps < 0, count = n)
    }

    /** The stored segments in [forward] direction, nearest first (for the history list). */
    fun segmentsFor(tabId: Long, forward: Boolean): List<TabSegments.Segment<ByteArray?>> {
        val segs = segments[tabId] ?: return emptyList()
        return if (forward) segs.forward else segs.back.asReversed()
    }

    /** Last index of the live WebView's list that forward may reach (null = all of it). */
    fun liveCut(tabId: Long): Int? = segments[tabId]?.liveCut

    /** The back / forward flags of a tab as the UI shows them: the WebView's own, or a stored segment further on. */
    fun navFlags(tabId: Long, canBack: Boolean, canForward: Boolean): Pair<Boolean, Boolean> {
        val segs = segments[tabId] ?: return canBack to canForward
        val index = if (segs.liveCut != null) core.webViews[tabId]?.let { runCatching { it.copyBackForwardList().currentIndex }.getOrNull() } ?: 0 else 0
        return segs.canGoBack(canBack) to segs.canGoForward(canForward, index)
    }

    private fun refreshNavState(tabId: Long) {
        val webView = core.webViews[tabId] ?: return
        val (back, forward) = navFlags(tabId, webView.canGoBack(), webView.canGoForward())
        core.update(tabId) { it.copy(canGoBack = back, canGoForward = forward) }
    }

    /**
     * A back / forward step of the live WebView would land on [targetUrl]. When that page belongs to another identity
     * (a history that predates the feature) it cannot be shown in this WebView: the tab swaps and loads it as a new
     * page. True = taken over.
     */
    fun interceptHistoryStep(tabId: Long, webView: WebView, targetUrl: String?): Boolean =
        targetUrl != null && takeOver(tabId, webView, targetUrl)

    // ---- Information for the UI ----

    /** The identity of the page a tab shows, for the site information sheet; null when the feature is off or there is no site. */
    fun infoFor(tabId: Long, url: String): IdentityInfo? {
        if (!enabled || core.isPrivate(tabId)) return null
        val site = SiteKey.ofUrl(url) ?: return null
        val identity = resolver.identityOf(site)
        return IdentityInfo(site, identity, resolver.membersOf(identity).take(MAX_MEMBERS_SHOWN))
    }

    /** "Link to another site...": [input] (a site or URL) shares an identity with the tab's site from now on. False when it is not a site. */
    fun link(tabId: Long, input: String): Boolean {
        val tab = core.tab(tabId) ?: return false
        val site = SiteKey.ofUrl(core.errorUrls[tabId] ?: tab.url) ?: return false
        val other = SiteKey.ofInput(input) ?: return false
        if (other == site) return false
        host.updateSettings { it.copy(identityLinks = IdentityGroups.link(it.identityLinks, site, other)) }
        return true
    }

    // ---- Settings changed ----

    /**
     * The feature was switched, or the linked sites changed: every live tab whose WebView is not on the profile its page
     * wants is rebuilt (on screen) or put to sleep (it wakes on the right one); the segments, which hold profiles, go.
     */
    fun onConfigChanged() {
        resolver = IdentityResolver(core.settings.identityLinks)
        segments.clear()
        tabProfile.clear()
        hints.clear()
        broken.clear()
        host.closeGlance()
        var changed = false
        for ((id, webView) in core.webViews.entries.toList()) {
            val tab = core.tabs.value.firstOrNull { it.id == id } ?: continue
            if (tab.isPrivate) continue
            val want = profileFor(tab)
            if (want == pool.profileNameOf(webView)) continue
            pool.rebuildWebView(id)
            changed = true
        }
        if (changed) pool.bumpGeneration()
        core.tabs.value.forEach { refreshNavState(it.id) }
        core.mainHandler.post(::prune)
    }

    // ---- Profile life cycle ----

    /** Profiles a tab can still use: live WebViews, tabs that would wake on one, segments, and queued WebViews. */
    private fun inUse(): Set<String> {
        val used = HashSet<String>()
        core.webViews.values.forEach { w -> pool.profileNameOf(w)?.let(used::add) }
        for (tab in core.tabs.value) {
            if (tab.isPrivate) continue
            if (tabProfile.containsKey(tab.id)) tabProfile[tab.id]?.let(used::add) else derive(tab.url)?.let(used::add)
        }
        segments.values.forEach { used += it.profiles() }
        hints.values.forEach { h -> h.profile?.let(used::add) }
        return used
    }

    /** Deletes the profiles unused for too long and the least recently used ones over the limit; nothing in use. */
    fun prune() {
        if (!supported) return
        if (!core.settings.siteIsolation && store.data.profiles.isEmpty() && pendingDelete.isEmpty()) return
        val existing = ProfileData.siteProfileNames()
        if (existing.isEmpty() && store.data.profiles.isEmpty()) return
        val now = System.currentTimeMillis()
        store.update { it.keeping(existing).adopting(existing, now) }
        val settings = core.settings
        val victims = IdentityLru.victims(store.data.entries, now, settings.identityMaxProfiles, settings.identityKeepDays, inUse())
        deleteProfiles((victims + pendingDelete).toSet() - inUse())
    }

    /**
     * Deletes [names] (profiles of sites). Tabs that run on one go to sleep first (their state is kept) and the ones that
     * were on screen wake again on a fresh profile; a profile that is still in use is retried at the next pruning.
     */
    private fun deleteProfiles(names: Set<String>) {
        if (!supported || names.isEmpty()) return
        pendingDelete.removeAll(names)
        core.glance.value?.id?.let { id -> if (core.webViews[id]?.let(pool::profileNameOf) in names) host.closeGlance() }
        val affected = core.tabs.value.map { it.id }.filter { id -> core.webViews[id]?.let(pool::profileNameOf) in names }
        val visible = affected.filter { it in host.visibleTabIds }
        affected.forEach(pool::sleep)
        val failed = ProfileData.delete(names)
        pendingDelete += failed
        store.update { it.without(names - failed.toSet()) }
        visible.forEach { pool.ensureLive(it)?.onResume() }
        if (affected.isNotEmpty()) pool.bumpGeneration()
    }

    /** "Clear this site's data" for the tab's identity: its profile (cookies, storage, cache) is deleted and made again empty. */
    fun clearIdentityOf(tabId: Long): Boolean {
        val tab = core.tab(tabId) ?: return false
        val identity = resolver.identityOfUrl(core.errorUrls[tabId] ?: tab.url) ?: return false
        deleteProfiles(setOf(ProfileNames.forIdentity(identity)))
        return true
    }

    /** "Clear all site identities": every site profile is deleted (tabs on screen reload on fresh ones). */
    fun clearAll() {
        deleteProfiles((ProfileData.siteProfileNames() + store.data.profiles.map { it.name }).toSet())
    }

    /** How many site profiles exist (settings). */
    fun profileCount(): Int = ProfileData.siteProfileNames().size

    /** A tab is gone. */
    fun forgetTab(tabId: Long) {
        segments.remove(tabId)
        tabProfile.remove(tabId)
        hints.remove(tabId)
        openerBound.remove(tabId)
        broken.remove(tabId)
        swapToken.remove(tabId)
    }

    private companion object {
        const val PRUNE_DELAY_MS = 20_000L
        const val MAX_MEMBERS_SHOWN = 8
    }
}

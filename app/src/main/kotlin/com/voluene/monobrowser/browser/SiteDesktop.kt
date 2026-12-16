package com.voluene.monobrowser.browser

import com.voluene.monobrowser.settings.SiteZoom

/**
 * "Desktop site" remembered per site (`AppSettings.desktopSites`, the same site keys as the per-site zoom). The mode
 * itself stays a per-tab flag: the site's default is applied when a tab moves to another site, so the menu's per-tab
 * switch holds while the tab stays on the site. Pure, unit-tested.
 */
object SiteDesktop {
    const val MAX_SITES = 500

    /** The site of a page or host; a mobile host is the same site as its desktop one (`m.youtube.com`). Null = no site. */
    fun key(urlOrHost: String?): String? = SiteZoom.key(urlOrHost?.let { DesktopMode.desktopUrl(it) ?: it })

    /**
     * What "desktop site" becomes when a tab moves from the site [from] to [to], or null to leave it as it is: a
     * remembered site turns it on, leaving a remembered site for one that is not turns it off again.
     */
    fun onSiteChange(from: String?, to: String?, remembered: Collection<String>): Boolean? = when {
        to == null || to == from -> null
        to in remembered -> true
        from != null && from in remembered -> false
        else -> null
    }

    /** [sites] with [key] remembered ([on]) or forgotten; the oldest go first past [MAX_SITES]. */
    fun with(sites: List<String>, key: String, on: Boolean): List<String> =
        if (on) (sites - key + key).takeLast(MAX_SITES) else sites - key
}

package com.voluene.monobrowser.settings

import kotlinx.serialization.Serializable

/** When pages load without images and video waits for a tap. */
@Serializable
enum class DataSaverMode { OFF, MOBILE, ALWAYS }

/**
 * What the default-network callbacks add up to (unit-tested). On a Wi-Fi to cellular handoff the new network may be
 * reported before the old one is lost: only losing the current one counts.
 */
class DefaultNetworkState<N : Any> {
    private var current: N? = null
    var mobileData = false
        private set

    /** [network] is the default one now; [mobile] null = its capabilities are still to come. */
    fun onNetwork(network: N?, mobile: Boolean? = null) {
        current = network
        if (network == null) mobileData = false else if (mobile != null) mobileData = mobile
    }

    fun onLost(network: N) {
        if (network == current) onNetwork(null)
    }
}

/** The data saver's decisions, apart from Android (unit-tested). */
object DataSaver {
    /**
     * "Mobile data" from the default network: a cellular one (also an unlimited plan reported as not metered), or any
     * metered one (a phone hotspot is Wi-Fi that costs mobile data). A VPN reports the transports under it.
     */
    fun isMobileData(cellular: Boolean, wifi: Boolean, notMetered: Boolean): Boolean = (cellular && !wifi) || !notMetered

    fun isActive(mode: DataSaverMode, mobileData: Boolean): Boolean = when (mode) {
        DataSaverMode.OFF -> false
        DataSaverMode.MOBILE -> mobileData
        DataSaverMode.ALWAYS -> true
    }

    /** What "Load images" allows: the page's host, `www.` or not. */
    fun site(host: String?): String = host.orEmpty().removePrefix("www.")

    /**
     * Document-start script of every frame while saving data. The gesture setting of the WebView lets muted videos
     * start by themselves (the usual autoplay), so those are paused too, until the user has played that video once.
     * Remembering the video keeps later play() calls (the media notification, a playlist in the same player) working.
     * Nothing of it is visible to the page: no marker a site could detect or set (the script is added once per document).
     */
    val AUTOPLAY_GUARD = """
        (function () {
          if (!navigator.userActivation) return;
          var played = new WeakSet();
          var has = played.has.bind(played), add = played.add.bind(played);
          function may(v) {
            if (v.tagName !== 'VIDEO' || has(v)) return true;
            if (!navigator.userActivation.isActive) return false;
            add(v);
            return true;
          }
          var play = HTMLMediaElement.prototype.play;
          HTMLMediaElement.prototype.play = function () {
            if (may(this)) return play.apply(this, arguments);
            return Promise.reject(new DOMException('Data saver', 'NotAllowedError'));
          };
          document.addEventListener('play', function (e) { if (!may(e.target)) e.target.pause(); }, true);
        })();
    """.trimIndent()

    /** Images of a tab showing [pageSite] stay unloaded ([allowedSite]: where the user asked this tab to load them). */
    fun blocksImages(active: Boolean, allowedSite: String?, pageSite: String): Boolean = active && allowedSite != pageSite
}

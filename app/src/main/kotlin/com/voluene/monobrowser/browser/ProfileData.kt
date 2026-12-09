package com.voluene.monobrowser.browser

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred

/**
 * The WebView data of the profiles the app made for sites (see [IdentityController]), for the code that wipes browsing
 * data: "Clear browsing data", "Clear data on exit" and the exit watcher all clear the default profile as before and then
 * every site profile with this. The private profile is not touched here (it has its own life cycle). Main thread.
 */
object ProfileData {
    /** Names of the site profiles that exist in the WebView right now. */
    fun siteProfileNames(): List<String> {
        if (!WebViewSupport.has(WebViewFeature.MULTI_PROFILE)) return emptyList()
        return runCatching { ProfileStore.getInstance().allProfileNames.filter(ProfileNames::isSiteProfile) }.getOrDefault(emptyList())
    }

    /** Removes the cookies of every site profile; each completion (the cookies are flushed) is reported to [track]. */
    fun removeCookies(track: (CompletableDeferred<Unit>) -> Unit) {
        for (name in siteProfileNames()) {
            val done = CompletableDeferred<Unit>()
            track(done)
            runCatching {
                val cookies = ProfileStore.getInstance().getProfile(name)?.cookieManager ?: run { done.complete(Unit); return@runCatching }
                cookies.removeAllCookies {
                    runCatching { cookies.flush() }
                    done.complete(Unit)
                }
            }.onFailure { done.complete(Unit) }
        }
    }

    /** Deletes the JavaScript storage (localStorage, IndexedDB, ...) of every site profile. */
    fun deleteStorage() {
        for (name in siteProfileNames()) {
            runCatching { ProfileStore.getInstance().getProfile(name)?.webStorage?.deleteAllData() }
        }
    }

    /**
     * Empties the HTTP cache of every site profile. A profile's cache can only be reached through one of its WebViews:
     * [live] gives one that is already there, otherwise a throwaway WebView is made on the profile (one at a time, each
     * in its own main-thread turn: making a WebView is not free).
     */
    fun clearCaches(context: Context, live: (String) -> WebView?) {
        val names = siteProfileNames()
        if (names.isEmpty()) return
        val handler = Handler(Looper.getMainLooper())
        val queue = ArrayDeque(names)
        fun next() {
            val name = queue.removeFirstOrNull() ?: return
            runCatching {
                val existing = live(name)
                if (existing != null) {
                    existing.clearCache(true)
                } else {
                    val web = WebView(context)
                    try {
                        WebViewCompat.setProfile(web, name)
                        web.clearCache(true)
                    } finally {
                        web.destroy()
                    }
                }
            }
            if (queue.isNotEmpty()) handler.postDelayed(::next, 50)
        }
        next()
    }

    /** Deletes [names]; returns the ones that could not be deleted (a profile still in use; the caller retries later). */
    fun delete(names: Collection<String>): List<String> {
        if (!WebViewSupport.has(WebViewFeature.MULTI_PROFILE)) return emptyList()
        val failed = ArrayList<String>()
        for (name in names) {
            runCatching { ProfileStore.getInstance().deleteProfile(name) }.onFailure { failed += name }
        }
        return failed
    }
}

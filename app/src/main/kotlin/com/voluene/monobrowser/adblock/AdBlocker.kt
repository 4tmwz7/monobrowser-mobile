package com.voluene.monobrowser.adblock

import android.webkit.WebView

enum class ResourceType { DOCUMENT, SUBDOCUMENT, SCRIPT, STYLESHEET, IMAGE, MEDIA, FONT, XHR, OTHER }

/**
 * Request filter. The real engine is adblock-rust called via JNI ([RustAdBlocker]); it is fast and
 * thread-safe, because it is called from WebView's IO threads.
 */
interface AdBlocker {
    /** [sourceUrl] is the URL of the top-level page the request belongs to (null when unknown). */
    fun shouldBlock(url: String, sourceUrl: String?, resourceType: ResourceType): Boolean

    /**
     * What to answer a subresource request with: [BlockDecision.Block] for an empty response, [BlockDecision.Redirect]
     * for a `$redirect` stand-in resource. The default only knows [shouldBlock].
     */
    fun decide(url: String, sourceUrl: String?, resourceType: ResourceType): BlockDecision =
        if (shouldBlock(url, sourceUrl, resourceType)) BlockDecision.Block else BlockDecision.Allow

    /**
     * Same as [decide] when the caller already verified [isActiveFor] for [sourceUrl] in the same request,
     * avoiding a duplicate exception-list lookup on the subresource hot path.
     */
    fun decideActive(url: String, sourceUrl: String?, resourceType: ResourceType): BlockDecision =
        decide(url, sourceUrl, resourceType)

    /** False when blocking is globally off or [host] (page host) is on the per-site exception list. */
    fun isEnabledFor(host: String?): Boolean = true

    /** Fast check for `shouldInterceptRequest`: false when disabled, engine not loaded yet, or [sourceUrl] is excepted. */
    fun isActiveFor(sourceUrl: String?): Boolean = isEnabledFor(sourceUrl)

    /** [isEnabledFor] for a page of a private (or normal) tab: a private tab has its own in-memory per-site switches. */
    fun isEnabledFor(host: String?, isPrivate: Boolean): Boolean = isEnabledFor(host)

    /** [isActiveFor] for a page of a private (or normal) tab. */
    fun isActiveFor(sourceUrl: String?, isPrivate: Boolean): Boolean = isActiveFor(sourceUrl)

    /** Hostname-specific cosmetic CSS for [pageUrl], or null when there is none / blocking is off for it. */
    fun cosmeticCss(pageUrl: String): String? = null

    /** [cosmeticCss] for a page of a private (or normal) tab. */
    fun cosmeticCss(pageUrl: String, isPrivate: Boolean): String? = cosmeticCss(pageUrl)

    /**
     * Scriptlets (`##+js(...)`) for [pageUrl] as one JavaScript source (run it through [CosmeticScript.wrapScriptlets]),
     * or null when there are none / blocking is off for the site.
     */
    fun injectedScript(pageUrl: String): String? = null

    /** [injectedScript] for a page of a private (or normal) tab. */
    fun injectedScript(pageUrl: String, isPrivate: Boolean): String? = injectedScript(pageUrl)

    /**
     * Called once for every new WebView: installs the cosmetic-filtering / scriptlet bridge and document-start script.
     * Implementations set [cosmeticAtDocumentStart] when the script is active.
     */
    fun attach(webView: WebView, isPrivate: Boolean = false) {}

    /** True when cosmetic filtering and scriptlets are injected at document start by [attach] (no per-navigation injection needed). */
    val cosmeticAtDocumentStart: Boolean get() = false
}

object NoOpAdBlocker : AdBlocker {
    override fun shouldBlock(url: String, sourceUrl: String?, resourceType: ResourceType): Boolean = false
}

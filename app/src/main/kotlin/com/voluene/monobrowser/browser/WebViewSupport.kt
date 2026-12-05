package com.voluene.monobrowser.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.webkit.WebViewFeature

/**
 * Guards around the system WebView provider. On old phones "Android System WebView" can be disabled, rolled back or
 * half-updated; then `WebViewFeature.isFeatureSupported` and the first `WebView(...)` throw, and an unguarded call
 * during the first composition is a crash loop the user cannot get out of.
 */
object WebViewSupport {
    /** `WebViewFeature.isFeatureSupported` that answers false instead of throwing (broken / missing provider). */
    fun has(feature: String): Boolean = runCatching { WebViewFeature.isFeatureSupported(feature) }.getOrDefault(false)

    /** The provider package, read without loading it; the Chrome-based default when it cannot be told. */
    fun providerPackage(): String =
        runCatching { android.webkit.WebView.getCurrentWebViewPackage()?.packageName }.getOrNull() ?: DEFAULT_PROVIDER

    /** "package version" of the provider for the fallback screen, or null when none is selected. */
    fun providerDescription(): String? = runCatching {
        android.webkit.WebView.getCurrentWebViewPackage()?.let { "${it.packageName} ${it.versionName}" }
    }.getOrNull()

    /** Opens the provider's store page (Play Store app, then the web page); false when nothing can show it. */
    fun openStorePage(context: Context): Boolean {
        val pkg = providerPackage()
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(market) }.isSuccess || runCatching { context.startActivity(web) }.isSuccess
    }

    /** Opens the system's app info page of the provider (where it can be enabled or updated). */
    fun openProviderSettings(context: Context): Boolean {
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${providerPackage()}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val all = Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(details) }.isSuccess || runCatching { context.startActivity(all) }.isSuccess
    }

    /**
     * True when the WebView failed because the provider app is really absent: none selected, disabled, or the
     * framework said so (`MissingWebViewPackageException`). Anything else (out of memory, a half-finished update) is a
     * failure to retry, not "install WebView".
     */
    fun providerMissing(error: Throwable?): Boolean {
        val pkg = runCatching { android.webkit.WebView.getCurrentWebViewPackage() }.getOrNull()
        return WebViewProblems.isMissing(
            providerFound = pkg != null,
            providerEnabled = pkg?.applicationInfo?.enabled != false,
            causes = WebViewProblems.causeNames(error),
        )
    }

    const val DEFAULT_PROVIDER = "com.google.android.webview"
}

/** Why pages cannot be shown: [missing] = the provider app is absent or disabled; otherwise a failure to retry. */
data class WebViewProblem(val missing: Boolean, val detail: String)

/** Pure part of [WebViewSupport.providerMissing]. */
object WebViewProblems {
    fun isMissing(providerFound: Boolean, providerEnabled: Boolean, causes: List<String>): Boolean =
        !providerFound || !providerEnabled || causes.any { it.endsWith("MissingWebViewPackageException") }

    /** Class names of [error] and its causes (bounded: cause chains can loop). */
    fun causeNames(error: Throwable?): List<String> =
        generateSequence(error) { it.cause?.takeIf { cause -> cause !== it } }.take(8).map { it.javaClass.name }.toList()
}

package com.voluene.monobrowser.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.webkit.WebSettings
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/** Whether sites in this browser can use passkeys. */
enum class PasskeySupport { SUPPORTED, NEEDS_ANDROID_9, NEEDS_WEBVIEW_UPDATE }

/**
 * Passkeys and security keys (WebAuthn). WebView does the ceremonies itself and the system's password manager stores the
 * keys; there is no vault of our own. WebView has WebAuthn off by default, and the browser level is the one that lets
 * any site use it (the app level only covers sites linked to the app with Digital Asset Links). On Android 14+ the
 * request goes through Credential Manager with the page's origin, hence CREDENTIAL_MANAGER_SET_ORIGIN in the manifest;
 * the password manager still decides whether it trusts this browser to speak for a site.
 */
object Passkeys {
    /** Passkeys need Android 9; a security key as a second factor can work below that, so [enable] does not ask. */
    const val MIN_SDK = 28

    fun support(sdk: Int, webViewSupportsWebAuthn: Boolean): PasskeySupport = when {
        sdk < MIN_SDK -> PasskeySupport.NEEDS_ANDROID_9
        !webViewSupportsWebAuthn -> PasskeySupport.NEEDS_WEBVIEW_UPDATE
        else -> PasskeySupport.SUPPORTED
    }

    fun current(): PasskeySupport = support(android.os.Build.VERSION.SDK_INT, WebViewSupport.has(WebViewFeature.WEB_AUTHENTICATION))

    /**
     * For every page WebView, private tabs included: nothing happens without the user's confirmation in the system's own
     * sheet, and no cookie or site data crosses over (password autofill works there too). A passkey saved from a private
     * tab stays in the password manager.
     */
    fun enable(settings: WebSettings) {
        if (!WebViewSupport.has(WebViewFeature.WEB_AUTHENTICATION)) return
        // A provider that rejects it only loses passkeys, not the whole tab.
        runCatching { WebSettingsCompat.setWebAuthenticationSupport(settings, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER) }
            .onFailure { android.util.Log.w("Passkeys", "WebAuthn unavailable", it) }
    }
}

/**
 * The system screen that picks the autofill service (the password manager that fills web forms), or the main settings
 * where a device has no such screen. False when neither opens.
 */
fun openAutofillSettings(context: Context): Boolean {
    val picker = Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:${context.packageName}"))
    return runCatching { context.startActivity(picker) }.isSuccess ||
        runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }.isSuccess
}

package com.voluene.monobrowser.util

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import com.voluene.monobrowser.settings.AppLanguage
import com.voluene.monobrowser.settings.SettingsCodec
import java.io.File
import java.util.Locale

/**
 * Per-app language. Android 13+ uses the platform `LocaleManager` (the system also lists the app in its
 * per-app language settings, see `locales_config.xml`); older versions wrap the Context with the saved
 * language (`attachBaseContext`) and recreate the Activity on change.
 */
object LocaleHelper {
    @Volatile private var cached: AppLanguage? = null
    /** Settings decoded early during pre-33 `attachBaseContext`, consumed once by `TabManager` to avoid parsing twice. */
    @Volatile private var preloadedSettings: com.voluene.monobrowser.settings.AppSettings? = null
    @Volatile private var preloadedExisted = false

    /**
     * Language saved in `settings.json`, read synchronously (tiny file) because it is needed before any UI. Read once per
     * process (the Application and every Activity ask for it before their first frame); [remember] keeps it current.
     */
    fun savedLanguage(context: Context): AppLanguage = cached ?: run {
        val file = File(context.filesDir, "settings.json")
        val decoded = if (file.isFile) runCatching { SettingsCodec.decode(file.readText()) }.getOrNull() else null
        if (decoded != null) {
            preloadedSettings = decoded
            preloadedExisted = true
        }
        (decoded?.language ?: AppLanguage.SYSTEM).also { cached = it }
    }

    /** Consumes the [AppSettings] already decoded by [savedLanguage] on pre-33, avoiding a duplicate disk read & JSON parse. */
    fun consumePreloadedSettings(): Pair<com.voluene.monobrowser.settings.AppSettings, Boolean>? {
        val s = preloadedSettings ?: return null
        val existed = preloadedExisted
        preloadedSettings = null
        preloadedExisted = false
        return s to existed
    }

    /** The user picked [language]: the next [savedLanguage] / [wrap] must not wait for settings.json to be written. */
    fun remember(language: AppLanguage) {
        cached = language
    }

    /** Locale of [language]: its own, or [system] for [AppLanguage.SYSTEM]. Pure. */
    fun localeFor(language: AppLanguage, system: Locale): Locale = language.tag?.let(Locale::forLanguageTag) ?: system

    /** Pre-33 fallback; on 33+ the platform already applies the app locale, so [base] is returned unchanged. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = savedLanguage(base).tag ?: return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    private class Localized(val base: Context, val language: AppLanguage, val context: Context)

    @Volatile private var localizedCache: Localized? = null

    /**
     * [base] (the Application) with the app's language as it is NOW. The Application's own resources keep the language the
     * process started with (pre-13 only [wrap] at launch applies it), so strings made from it (toasts, messages, the
     * error pages written into WebView) came out in the old language until the process restarted. 33+ already
     * follows the platform's app locale, so [base] is returned unchanged. The wrapper is reused until the language changes.
     */
    fun localized(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val language = savedLanguage(base)
        localizedCache?.takeIf { it.base === base && it.language == language }?.let { return it.context }
        val locale = localeFor(language, android.content.res.Resources.getSystem().configuration.locales[0])
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        val context = base.createConfigurationContext(config)
        localizedCache = Localized(base, language, context)
        return context
    }

    /** Language code of [context]'s resources (what a generated page declares in `<html lang>`). */
    fun languageOf(context: Context): String = context.resources.configuration.locales[0].language

    /**
     * Applies [language] after the user changed it. Returns true when the caller must recreate its Activity
     * (pre-33); on 33+ the platform recreates it by itself.
     */
    fun apply(context: Context, language: AppLanguage): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val manager = context.getSystemService(LocaleManager::class.java)
            val wanted = language.tag?.let(LocaleList::forLanguageTags) ?: LocaleList.getEmptyLocaleList()
            if (manager.applicationLocales != wanted) manager.applicationLocales = wanted
            return false
        }
        return true
    }

    /** Language the current process runs with (for pages generated in native code, e.g. error pages). */
    fun currentLanguage(): String = Locale.getDefault().language
}

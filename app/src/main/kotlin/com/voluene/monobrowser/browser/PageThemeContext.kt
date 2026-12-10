package com.voluene.monobrowser.browser

import android.app.Activity
import android.content.Context
import android.content.MutableContextWrapper
import android.content.res.Resources

/**
 * Context a page WebView is created with. Chromium WebView derives `prefers-color-scheme` (and whether algorithmic
 * darkening may apply) from `android:isLightTheme` of this context's theme, so the page theme is decoupled from the
 * browser UI by switching [dark]; the WebView re-reads it whenever its preferences are recomputed.
 *
 * Uses [MutableContextWrapper] so Chromium's `ContextUtils.activityFromContext()` sees the live [Activity] while one
 * is attached (required for text selection floating toolbars, `ActionMode`, and `PROCESS_TEXT` actions) and reverts to
 * [fallbackBase] when the Activity is destroyed so the Activity never leaks across WebViews kept by the ViewModel.
 */
class PageThemeContext(
    private val fallbackBase: Context,
    initialActivity: Activity? = null,
) : MutableContextWrapper(initialActivity?.takeUnless { it.isDestroyed || it.isFinishing } ?: fallbackBase) {
    @Volatile var dark: Boolean = false

    private val lightTheme: Resources.Theme by lazy {
        fallbackBase.resources.newTheme().apply { applyStyle(android.R.style.Theme_Material_Light_NoActionBar, true) }
    }
    private val darkTheme: Resources.Theme by lazy {
        fallbackBase.resources.newTheme().apply { applyStyle(android.R.style.Theme_Material_NoActionBar, true) }
    }

    /** Switches the underlying base context to [activity] while alive, or back to [fallbackBase] on detach/destroy. */
    fun attachActivity(activity: Activity?) {
        val target = activity?.takeUnless { it.isDestroyed || it.isFinishing } ?: fallbackBase
        if (baseContext !== target) baseContext = target
    }

    override fun getTheme(): Resources.Theme = if (dark) darkTheme else lightTheme
}

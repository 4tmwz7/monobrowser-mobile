package com.voluene.monobrowser.browser

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources

/**
 * Context a page WebView is created with. Chromium WebView derives `prefers-color-scheme` (and whether algorithmic
 * darkening may apply) from `android:isLightTheme` of this context's theme, so the page theme is decoupled from the
 * browser UI by switching [dark]; the WebView re-reads it whenever its preferences are recomputed.
 */
class PageThemeContext(base: Context, private val windowOwner: () -> Context? = { null }) : ContextWrapper(base) {
    @Volatile var dark: Boolean = false

    private val lightTheme: Resources.Theme by lazy {
        resources.newTheme().apply { applyStyle(android.R.style.Theme_Material_Light_NoActionBar, true) }
    }
    private val darkTheme: Resources.Theme by lazy {
        resources.newTheme().apply { applyStyle(android.R.style.Theme_Material_NoActionBar, true) }
    }

    override fun getTheme(): Resources.Theme = if (dark) darkTheme else lightTheme

    /**
     * The window manager of the activity that shows the page, not that of a display context. Chromium takes the window's
     * size from `getCurrentWindowMetrics()` of its container's context and treats whatever part of the page lies below
     * it as covered by the keyboard: it shrinks the visual viewport (so the compositor draws only the top part of the
     * page, the rest stays flat grey). A display context reports the size the window had when the process started and
     * never follows a resize, so a DeX window made larger afterwards lost its lower part while scrolling.
     */
    override fun getSystemService(name: String): Any? {
        if (name == Context.WINDOW_SERVICE) {
            val owner = windowOwner()
            if (owner != null) return owner.getSystemService(name)
        }
        return super.getSystemService(name)
    }
}

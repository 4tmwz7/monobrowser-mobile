package com.voluene.monobrowser.ui.theme

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.ResolvedTheme
import com.voluene.monobrowser.settings.ThemeTokens
import com.voluene.monobrowser.settings.Themes

/** Colours of filled and selected controls: [fill] the control, [on] what is drawn on it. */
@Immutable
data class Accent(val fill: Color, val on: Color)

/** Set by `MonoTheme` while a colour palette is on; null = controls are filled with the text colour (see [accent]). */
val LocalAccent = staticCompositionLocalOf<Accent?> { null }

/** The accent in use: the palette's primary, else the text colour on the background (black on white, as it was). */
val accent: Accent
    @Composable get() = LocalAccent.current
        ?: MaterialTheme.colorScheme.let { Accent(it.onBackground, it.background) }

@RequiresApi(Build.VERSION_CODES.S)
private fun dynamicTheme(context: Context, dark: Boolean): ResolvedTheme =
    (if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).toResolved(dark)

private fun hex(color: Color) = "#%06x".format(color.toArgb() and 0xFFFFFF)

private fun ColorScheme.toResolved(dark: Boolean) = ResolvedTheme(
    dark = dark, background = hex(surface), onBackground = hex(onSurface),
    surfaceVariant = hex(surfaceVariant), onSurfaceVariant = hex(onSurfaceVariant),
    primary = hex(primary), onPrimary = hex(onPrimary),
    outline = hex(outline), outlineVariant = hex(outlineVariant),
    error = hex(error), onError = hex(onError),
)

/** The wallpaper colours as a theme; null below Android 12 (then `Themes.resolve` falls back to the blue palette). */
fun dynamicThemeProvider(context: Context): ((Boolean) -> ResolvedTheme)? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ({ dark -> dynamicTheme(context, dark) }) else null

/** What the UI paints with for [settings]. */
fun resolveTheme(context: Context, settings: AppSettings, systemDark: Boolean): ResolvedTheme = Themes.resolve(
    settings.themeId, settings.themeMode, systemDark, settings.customTheme, settings.appPalette, dynamicThemeProvider(context),
)

/** The colours in use as editor tokens (see `Themes.tokens`). */
fun themeTokens(context: Context, settings: AppSettings, systemDark: Boolean): ThemeTokens = Themes.tokens(
    settings.themeId, settings.themeMode, systemDark, settings.customTheme, settings.appPalette, dynamicThemeProvider(context),
)

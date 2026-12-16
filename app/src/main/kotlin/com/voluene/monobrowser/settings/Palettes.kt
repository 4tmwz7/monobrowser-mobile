package com.voluene.monobrowser.settings

import kotlinx.serialization.Serializable

/**
 * Colour palette of the default theme (the light/dark one; the ready-made and custom themes bring their own colours).
 * MONO is the strict black and white look, DYNAMIC takes the wallpaper's colours (Material You, Android 12+), the
 * rest are fixed Material 3 tonal palettes.
 */
@Serializable
enum class AppPalette { MONO, DYNAMIC, BLUE, GREEN, PURPLE, ORANGE, ROSE }

/** The rules of [AppPalette] and the colours of the fixed palettes. Pure. */
object Palettes {
    /** `Build.VERSION_CODES.S`: the first Android with wallpaper colours. */
    const val DYNAMIC_MIN_SDK = 31

    /** What is painted for [palette] on a device with [sdkInt]: a restored DYNAMIC falls back to BLUE below Android 12. */
    fun effective(palette: AppPalette, sdkInt: Int): AppPalette =
        if (palette == AppPalette.DYNAMIC && sdkInt < DYNAMIC_MIN_SDK) AppPalette.BLUE else palette

    /** The palettes the pickers offer on a device with [sdkInt]. */
    fun available(sdkInt: Int): List<AppPalette> =
        AppPalette.entries.filter { it != AppPalette.DYNAMIC || sdkInt >= DYNAMIC_MIN_SDK }

    /** The palette a look starts with while the user has not picked one. */
    fun defaultFor(style: UiStyle, sdkInt: Int): AppPalette = when (style) {
        UiStyle.MONO -> AppPalette.MONO
        UiStyle.MATERIAL -> effective(AppPalette.DYNAMIC, sdkInt)
    }

    /** [s] with the palette the user picked: it sticks, and the default theme (the one a palette colours) is selected. */
    fun choose(s: AppSettings, palette: AppPalette): AppSettings =
        s.copy(appPalette = palette, appPaletteChosen = true, themeId = Themes.DEFAULT_ID)

    /** The fixed colours of [palette]; null for MONO (the default theme's own) and DYNAMIC (read from the system). */
    fun preset(palette: AppPalette, dark: Boolean): ResolvedTheme? = when (palette) {
        AppPalette.MONO, AppPalette.DYNAMIC -> null
        AppPalette.BLUE -> if (dark) BLUE_DARK else BLUE_LIGHT
        AppPalette.GREEN -> if (dark) GREEN_DARK else GREEN_LIGHT
        AppPalette.PURPLE -> if (dark) PURPLE_DARK else PURPLE_LIGHT
        AppPalette.ORANGE -> if (dark) ORANGE_DARK else ORANGE_LIGHT
        AppPalette.ROSE -> if (dark) ROSE_DARK else ROSE_LIGHT
    }

    // Generated with Material color utilities (HCT tonal palettes: accent chroma >= 48, neutrals 4 and 8 to keep the
    // surfaces calm; Material 3 tone steps).

    private fun light(
        background: String, onBackground: String, surfaceVariant: String, onSurfaceVariant: String,
        primary: String, outline: String, outlineVariant: String,
    ) = ResolvedTheme(
        dark = false, background = background, onBackground = onBackground, surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant, primary = primary, onPrimary = "#ffffff", outline = outline,
        outlineVariant = outlineVariant, error = "#ba1a1a", onError = "#ffffff",
    )

    private fun dark(
        background: String, onBackground: String, surfaceVariant: String, onSurfaceVariant: String,
        primary: String, onPrimary: String, outline: String, outlineVariant: String,
    ) = ResolvedTheme(
        dark = true, background = background, onBackground = onBackground, surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant, primary = primary, onPrimary = onPrimary, outline = outline,
        outlineVariant = outlineVariant, error = "#ffb4ab", onError = "#690005",
    )

    private val BLUE_LIGHT = light("#faf9fd", "#1a1b1e", "#e9e7ec", "#44474e", "#005db7", "#74777f", "#c4c6cf")
    private val BLUE_DARK = dark("#121316", "#e3e2e6", "#292a2d", "#c4c6cf", "#a9c7ff", "#003063", "#8e9099", "#44474e")
    private val GREEN_LIGHT = light("#f9faf3", "#1a1c19", "#e8e9e2", "#424940", "#1b6d24", "#72796f", "#c2c9bd")
    private val GREEN_DARK = dark("#121411", "#e2e3dd", "#282b27", "#c2c9bd", "#88d982", "#003909", "#8c9388", "#424940")
    private val PURPLE_LIGHT = light("#fdf8fd", "#1c1b1e", "#ece7eb", "#49454e", "#6750a4", "#7a757f", "#cac4cf")
    private val PURPLE_DARK = dark("#141316", "#e6e1e6", "#2b292d", "#cac4cf", "#cfbcff", "#381e72", "#948f99", "#49454e")
    private val ORANGE_LIGHT = light("#fff8f6", "#201a17", "#f2e6e0", "#52443c", "#9b4500", "#85746b", "#d7c2b8")
    private val ORANGE_DARK = dark("#18120f", "#ece0db", "#2f2925", "#d7c2b8", "#ffb68d", "#532200", "#9f8d84", "#52443c")
    private val ROSE_LIGHT = light("#fff8f7", "#201a1b", "#f2e5e6", "#514346", "#aa2e5a", "#847376", "#d6c2c5")
    private val ROSE_DARK = dark("#171213", "#ece0e1", "#2f2829", "#d6c2c5", "#ffb1c3", "#66002d", "#9e8c8f", "#514346")
}

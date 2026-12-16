package com.voluene.monobrowser.settings

/**
 * What the "Colours" control has marked: a palette of the default theme, or a theme that brings colours of its own.
 * Follows what [Themes.resolve] paints. Pure.
 */
sealed interface ColourChoice {
    data class Palette(val palette: AppPalette) : ColourChoice
    data class Ready(val preset: ThemePreset) : ColourChoice
    data class Custom(val colours: CustomTheme) : ColourChoice

    /** A ready-made or custom theme is light or dark by its own colours: the "Light / dark" setting does nothing then. */
    val fixesLightDark: Boolean get() = this !is Palette

    companion object {
        fun of(s: AppSettings, sdkInt: Int): ColourChoice {
            val custom = s.customTheme
            if (s.themeId == CustomThemes.ID && custom != null) return Custom(CustomThemes.sanitize(custom))
            return Themes.find(s.themeId)?.let(::Ready) ?: Palette(Palettes.effective(s.appPalette, sdkInt))
        }
    }
}

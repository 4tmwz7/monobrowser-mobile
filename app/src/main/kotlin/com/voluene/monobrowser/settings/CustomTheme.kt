package com.voluene.monobrowser.settings

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** The nine colour tokens of the desktop theme editor, in the order the editor lists them. */
enum class ThemeToken { BG, SURFACE, SURFACE2, FG, MUTED, ACCENT, ON_ACCENT, BORDER, DANGER }

/**
 * The user's own colours (`custom` of the desktop's `{ id: "custom", custom: { bg, surface, surface2, fg, muted, accent,
 * onAccent, border, danger } }`: same keys, `#rrggbb`). Missing keys fall back to the default light colours, like the
 * desktop's `normalizeThemeColors`. Always run it through [CustomThemes.sanitize] when it comes from a file.
 */
@Serializable
data class CustomTheme(
    val bg: String = "#ffffff",
    val surface: String = "#f2f2f2",
    val surface2: String = "#e6e6e6",
    val fg: String = "#000000",
    val muted: String = "#333333",
    val accent: String = "#000000",
    val onAccent: String = "#ffffff",
    val border: String = "#e6e6e6",
    val danger: String = "#000000",
) {
    operator fun get(token: ThemeToken): String = when (token) {
        ThemeToken.BG -> bg
        ThemeToken.SURFACE -> surface
        ThemeToken.SURFACE2 -> surface2
        ThemeToken.FG -> fg
        ThemeToken.MUTED -> muted
        ThemeToken.ACCENT -> accent
        ThemeToken.ON_ACCENT -> onAccent
        ThemeToken.BORDER -> border
        ThemeToken.DANGER -> danger
    }

    fun with(token: ThemeToken, hex: String): CustomTheme = when (token) {
        ThemeToken.BG -> copy(bg = hex)
        ThemeToken.SURFACE -> copy(surface = hex)
        ThemeToken.SURFACE2 -> copy(surface2 = hex)
        ThemeToken.FG -> copy(fg = hex)
        ThemeToken.MUTED -> copy(muted = hex)
        ThemeToken.ACCENT -> copy(accent = hex)
        ThemeToken.ON_ACCENT -> copy(onAccent = hex)
        ThemeToken.BORDER -> copy(border = hex)
        ThemeToken.DANGER -> copy(danger = hex)
    }
}

/** Hue (0..360), saturation and value (0..1) of a colour; what the editor's sliders edit. */
data class Hsv(val h: Float, val s: Float, val v: Float)

/** A pair of colours of the custom theme that is hard to read together. */
enum class ContrastPair { TEXT_ON_BG, TEXT_ON_ACCENT, MUTED_ON_BG }

data class ContrastWarning(val pair: ContrastPair, val ratio: Double)

/** Pure logic of the custom theme editor (validation, hex parsing, deriving from a theme, contrast checks). */
object CustomThemes {
    const val ID = "custom"

    /** WCAG AA for normal text; below it the editor warns (it never blocks). */
    const val MIN_CONTRAST = 4.5

    /**
     * `#rrggbb` (lower case) from what the user typed: `#rgb`, `rgb`, `#rrggbb` or `rrggbb`, surrounding blanks ignored.
     * Null when it is not a colour.
     */
    fun normalizeHex(input: String): String? {
        val t = input.trim().removePrefix("#")
        if (t.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
        return when (t.length) {
            6 -> "#" + t.lowercase()
            3 -> "#" + t.lowercase().map { "$it$it" }.joinToString("")
            else -> null
        }
    }

    /** Every token as a valid `#rrggbb`; an invalid one is replaced by the default light colour of that token. */
    fun sanitize(c: CustomTheme): CustomTheme {
        val base = CustomTheme()
        return ThemeToken.entries.fold(c) { acc, token -> acc.with(token, normalizeHex(c[token]) ?: base[token]) }
    }

    fun fromTokens(t: ThemeTokens) = CustomTheme(
        bg = t.bg, surface = t.surface, surface2 = t.surface2, fg = t.fg, muted = t.muted,
        accent = t.accent, onAccent = t.onAccent, border = t.border, danger = t.danger,
    )

    /** Like the desktop's `withScheme`: dark when the background is darker than the text. */
    fun toTokens(c: CustomTheme) = ThemeTokens(
        dark = Themes.luminance(c.bg) < Themes.luminance(c.fg),
        bg = c.bg, surface = c.surface, surface2 = c.surface2, fg = c.fg, muted = c.muted,
        accent = c.accent, onAccent = c.onAccent, border = c.border, danger = c.danger,
    )

    /**
     * The theme that results from changing [token] of [current] (the colours of the theme in use) to what was typed:
     * null when [input] is not a colour. This is "changing any colour switches to a custom theme based on it".
     */
    fun edit(current: CustomTheme, token: ThemeToken, input: String): CustomTheme? =
        normalizeHex(input)?.let { current.with(token, it) }

    /** Colour pairs below [MIN_CONTRAST] (worst first); the editor shows them as a warning. */
    fun warnings(c: CustomTheme): List<ContrastWarning> = buildList {
        val safe = sanitize(c)
        fun check(pair: ContrastPair, a: String, b: String) {
            val ratio = Themes.contrastRatio(a, b)
            if (ratio < MIN_CONTRAST) add(ContrastWarning(pair, ratio))
        }
        check(ContrastPair.TEXT_ON_BG, safe.fg, safe.bg)
        check(ContrastPair.TEXT_ON_ACCENT, safe.onAccent, safe.accent)
        check(ContrastPair.MUTED_ON_BG, safe.muted, safe.bg)
    }.sortedBy { it.ratio }

    fun hexToHsv(hex: String): Hsv {
        val r = hex.substring(1, 3).toInt(16) / 255f
        val g = hex.substring(3, 5).toInt(16) / 255f
        val b = hex.substring(5, 7).toInt(16) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val d = max - min
        val h = when {
            d == 0f -> 0f
            max == r -> 60f * (((g - b) / d) % 6f)
            max == g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        return Hsv(if (h < 0f) h + 360f else h, if (max == 0f) 0f else d / max, max)
    }

    fun hsvToHex(hsv: Hsv): String {
        val h = ((hsv.h % 360f) + 360f) % 360f
        val s = hsv.s.coerceIn(0f, 1f)
        val v = hsv.v.coerceIn(0f, 1f)
        val c = v * s
        val x = c * (1f - kotlin.math.abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (r, g, b) = when ((h / 60f).toInt()) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun part(f: Float) = ((f + m) * 255f).roundToInt().coerceIn(0, 255).toString(16).padStart(2, '0')
        return "#${part(r)}${part(g)}${part(b)}"
    }
}

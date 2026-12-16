package com.voluene.monobrowser.ui.onboarding

import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.BarStyle
import com.voluene.monobrowser.settings.Palettes
import com.voluene.monobrowser.settings.SearchEngine
import com.voluene.monobrowser.settings.SettingsCodec
import com.voluene.monobrowser.settings.UiStyle
import com.voluene.monobrowser.ui.common.NavigationMode

/** The pages of the first-launch flow, in order. */
enum class OnboardingStep { LANGUAGE, LOOK, COLORS, SEARCH, BAR, GESTURES, DEFAULT_BROWSER }

/** Pure step arithmetic (desktop `onboarding.ts`: clampStep / nextStep / prevStep / isLastStep). */
object OnboardingSteps {
    val COUNT: Int = OnboardingStep.entries.size
    fun clamp(index: Int) = index.coerceIn(0, COUNT - 1)
    fun next(index: Int) = minOf(COUNT - 1, index + 1)
    fun prev(index: Int) = maxOf(0, index - 1)
    fun isLast(index: Int) = index >= COUNT - 1
    fun stepAt(index: Int): OnboardingStep = OnboardingStep.entries[clamp(index)]

    /** +1 when moving forward, -1 backward, 0 when staying (picks the direction of the slide between pages). */
    fun direction(from: Int, to: Int): Int = to.compareTo(from)
}

/** What the "bar" page tells the user about the system navigation. */
enum class BarNavNote {
    /** The bar is on top of the screen: the system gesture line and the navigation buttons are far from it. */
    AT_TOP,

    /** Gesture navigation + floating bar: the bar is raised above the system gesture line. */
    RAISED_ABOVE_GESTURE_LINE,

    /** Gesture navigation + docked bar: the bar touches the gesture line, a swipe from the edge may go home. */
    TOUCHES_GESTURE_LINE,

    /** Navigation buttons: the bar sits above them. */
    ABOVE_BUTTONS,
}

/** What the gestures page tells the user about the bar and the system navigation. */
enum class GesturesNavNote { AT_TOP, RAISED, DOCKED, BUTTONS }

object OnboardingLogic {
    /** The welcome flow is on screen: on a new installation ([done] false), or asked for [again] in the settings. */
    fun isShown(done: Boolean, again: Boolean): Boolean = !done || again

    /** A new installation starts in the MATERIAL style; the user can switch to MONO on the "look" page. */
    fun seedLook(s: AppSettings, sdkInt: Int): AppSettings = withLook(s, UiStyle.MATERIAL, sdkInt)

    /** [s] in [style]; the palette follows the look until the user picks one. */
    fun withLook(s: AppSettings, style: UiStyle, sdkInt: Int): AppSettings =
        s.copy(uiStyle = style, appPalette = if (s.appPaletteChosen) s.appPalette else Palettes.defaultFor(style, sdkInt))

    /** Whether the bar is a floating pill with this setting and navigation mode (AUTO: floating with gestures, docked with buttons). */
    fun isFloating(style: BarStyle, nav: NavigationMode): Boolean = when (style) {
        BarStyle.FLOATING -> true
        BarStyle.DOCKED -> false
        BarStyle.AUTO -> nav == NavigationMode.GESTURES
    }

    /** What the bar page says about the system navigation; [atTop] = the bar's resolved position (AUTO included). */
    fun barNote(style: BarStyle, nav: NavigationMode, atTop: Boolean): BarNavNote = when {
        atTop -> BarNavNote.AT_TOP
        nav == NavigationMode.BUTTONS -> BarNavNote.ABOVE_BUTTONS
        isFloating(style, nav) -> BarNavNote.RAISED_ABOVE_GESTURE_LINE
        else -> BarNavNote.TOUCHES_GESTURE_LINE
    }

    /** What the gestures page says under the demo; the bar on top wins over the navigation mode. */
    fun gesturesNote(style: BarStyle, nav: NavigationMode, atTop: Boolean): GesturesNavNote = when {
        atTop -> GesturesNavNote.AT_TOP
        nav == NavigationMode.BUTTONS -> GesturesNavNote.BUTTONS
        isFloating(style, nav) -> GesturesNavNote.RAISED
        else -> GesturesNavNote.DOCKED
    }

    /** The engines the search page lists (the custom address has its own row). */
    val ENGINES: List<SearchEngine> = SearchEngine.entries.filter { it != SearchEngine.CUSTOM }

    /** [s] using the custom search address [text], or null while it is not a valid one (http(s), contains `{query}`). */
    fun withCustomSearch(s: AppSettings, text: String): AppSettings? {
        val url = text.trim()
        // The example address is only a hint: the settings sanitiser would silently turn it back into Google.
        return if (SettingsCodec.isValidSearchUrl(url) && url != AppSettings.DEFAULT_CUSTOM_SEARCH_URL) s.copy(customSearchUrl = url, searchEngine = SearchEngine.CUSTOM) else null
    }

    /** Text the custom address field starts with: the stored address when the custom engine is in use, else empty. */
    fun customFieldInitial(s: AppSettings): String = if (s.searchEngine == SearchEngine.CUSTOM) s.customSearchUrl else ""

    /** The custom-address row is open but holds no usable address: the page must not be left (the row would lie about the engine). */
    fun searchBlocked(customOpen: Boolean, text: String, s: AppSettings): Boolean = customOpen && withCustomSearch(s, text) == null
}

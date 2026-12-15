package com.voluene.monobrowser.ui.onboarding

import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.BarStyle
import com.voluene.monobrowser.settings.SearchEngine
import com.voluene.monobrowser.settings.SettingsCodec
import com.voluene.monobrowser.settings.UiStyle
import com.voluene.monobrowser.ui.common.NavigationMode

/** The pages of the first-launch flow, in order. */
enum class OnboardingStep { LANGUAGE, LOOK, SEARCH, BAR, GESTURES, DEFAULT_BROWSER }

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
    /** Gesture navigation + floating bar: the bar is raised above the system gesture line. */
    RAISED_ABOVE_GESTURE_LINE,

    /** Gesture navigation + docked bar: the bar touches the gesture line, a swipe from the edge may go home. */
    TOUCHES_GESTURE_LINE,

    /** Navigation buttons: the bar sits above them. */
    ABOVE_BUTTONS,
}

object OnboardingLogic {
    /** A new installation starts in the MATERIAL style; the user can switch to MONO on the "look" page. */
    fun seedLook(s: AppSettings): AppSettings = if (s.uiStyle == UiStyle.MATERIAL) s else s.copy(uiStyle = UiStyle.MATERIAL)

    /** Whether the bar is a floating pill with this setting and navigation mode (AUTO: floating with gestures, docked with buttons). */
    fun isFloating(style: BarStyle, nav: NavigationMode): Boolean = when (style) {
        BarStyle.FLOATING -> true
        BarStyle.DOCKED -> false
        BarStyle.AUTO -> nav == NavigationMode.GESTURES
    }

    fun barNote(style: BarStyle, nav: NavigationMode): BarNavNote = when {
        nav == NavigationMode.BUTTONS -> BarNavNote.ABOVE_BUTTONS
        isFloating(style, nav) -> BarNavNote.RAISED_ABOVE_GESTURE_LINE
        else -> BarNavNote.TOUCHES_GESTURE_LINE
    }

    /** The engines the search page lists (the custom address has its own row). */
    val ENGINES: List<SearchEngine> = SearchEngine.entries.filter { it != SearchEngine.CUSTOM }

    /** [s] using the custom search address [text], or null while it is not a valid one (http(s), contains `{query}`). */
    fun withCustomSearch(s: AppSettings, text: String): AppSettings? {
        val url = text.trim()
        return if (SettingsCodec.isValidSearchUrl(url)) s.copy(customSearchUrl = url, searchEngine = SearchEngine.CUSTOM) else null
    }

    /** Text the custom address field starts with: the stored address when the custom engine is in use, else empty. */
    fun customFieldInitial(s: AppSettings): String = if (s.searchEngine == SearchEngine.CUSTOM) s.customSearchUrl else ""
}

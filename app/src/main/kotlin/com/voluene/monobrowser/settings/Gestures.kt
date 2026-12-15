package com.voluene.monobrowser.settings

import kotlinx.serialization.Serializable

/** What a swipe on the address bar can do. */
@Serializable
enum class GestureAction {
    NONE,

    /** The tab sidebar slides in from the left edge. */
    TAB_SIDEBAR,
    NEW_TAB,

    /** The tab used before this one (like Alt+Tab). */
    PREVIOUS_USED_TAB,

    /** The classic behaviour: the neighbouring tab in the swipe's direction (a new tab past the last one). Sideways swipes only. */
    NEIGHBOUR_TABS,
    TAB_GRID,
    BACK,
    FORWARD,
    RELOAD,
    CLOSE_TAB,
}

/** The swipes of the address bar that can be assigned an action. */
@Serializable
enum class BarGesture { SWIPE_RIGHT, SWIPE_LEFT, SWIPE_UP }

/** NEW and CLASSIC are the two ready-made sets; CUSTOM = the user assigned the actions one by one. */
@Serializable
enum class GesturePreset { NEW, CLASSIC, CUSTOM }

/** Assignments of [GestureAction] to the bar's swipes: the presets, what each swipe may do, and the settings fields. Pure, unit-tested. */
object GestureBindings {
    private val NEW_SET: Map<BarGesture, GestureAction> = mapOf(
        BarGesture.SWIPE_RIGHT to GestureAction.TAB_SIDEBAR,
        BarGesture.SWIPE_LEFT to GestureAction.PREVIOUS_USED_TAB,
        BarGesture.SWIPE_UP to GestureAction.NEW_TAB,
    )
    private val CLASSIC_SET: Map<BarGesture, GestureAction> = mapOf(
        BarGesture.SWIPE_RIGHT to GestureAction.NEIGHBOUR_TABS,
        BarGesture.SWIPE_LEFT to GestureAction.NEIGHBOUR_TABS,
        BarGesture.SWIPE_UP to GestureAction.TAB_GRID,
    )

    /** The assignments of a preset. CUSTOM has none of its own: it starts from NEW (what the settings defaults are). */
    fun preset(p: GesturePreset): Map<BarGesture, GestureAction> = if (p == GesturePreset.CLASSIC) CLASSIC_SET else NEW_SET

    /** What a swipe does in the default (NEW) set; also what a disallowed stored action falls back to. */
    fun default(g: BarGesture): GestureAction = NEW_SET.getValue(g)

    /** Actions the user can pick for [g], in the order a picker lists them. [GestureAction.NEIGHBOUR_TABS] makes sense only sideways. */
    fun allowed(g: BarGesture): List<GestureAction> =
        if (g == BarGesture.SWIPE_UP) GestureAction.entries.filter { it != GestureAction.NEIGHBOUR_TABS } else GestureAction.entries.toList()

    fun isAllowed(g: BarGesture, a: GestureAction): Boolean = a in allowed(g)

    /** [a] if the swipe [g] may do it, otherwise the default action of [g]. */
    fun sanitize(g: BarGesture, a: GestureAction): GestureAction = if (isAllowed(g, a)) a else default(g)

    /** The action of each swipe as the settings hold it (a disallowed one reads as the default). */
    fun resolve(settings: AppSettings): Map<BarGesture, GestureAction> = mapOf(
        BarGesture.SWIPE_RIGHT to sanitize(BarGesture.SWIPE_RIGHT, settings.gestureSwipeRight),
        BarGesture.SWIPE_LEFT to sanitize(BarGesture.SWIPE_LEFT, settings.gestureSwipeLeft),
        BarGesture.SWIPE_UP to sanitize(BarGesture.SWIPE_UP, settings.gestureSwipeUp),
    )

    /** The preset whose assignments are exactly [map]; CUSTOM when none (or when a swipe is missing). */
    fun detectPreset(map: Map<BarGesture, GestureAction>): GesturePreset = when (map) {
        NEW_SET -> GesturePreset.NEW
        CLASSIC_SET -> GesturePreset.CLASSIC
        else -> GesturePreset.CUSTOM
    }

    /** Settings with [p] applied: NEW and CLASSIC set all three swipes; CUSTOM keeps the current ones. */
    fun apply(settings: AppSettings, p: GesturePreset): AppSettings {
        if (p == GesturePreset.CUSTOM) return settings.copy(gesturePreset = GesturePreset.CUSTOM)
        val set = preset(p)
        return settings.copy(
            gesturePreset = p,
            gestureSwipeRight = set.getValue(BarGesture.SWIPE_RIGHT),
            gestureSwipeLeft = set.getValue(BarGesture.SWIPE_LEFT),
            gestureSwipeUp = set.getValue(BarGesture.SWIPE_UP),
        )
    }

    /**
     * Settings with one swipe reassigned. Always CUSTOM, also when the three swipes happen to match a ready-made set
     * again: the user is picking actions one by one (see [sanitize]).
     */
    fun assign(settings: AppSettings, g: BarGesture, a: GestureAction): AppSettings {
        val action = sanitize(g, a)
        val next = when (g) {
            BarGesture.SWIPE_RIGHT -> settings.copy(gestureSwipeRight = action)
            BarGesture.SWIPE_LEFT -> settings.copy(gestureSwipeLeft = action)
            BarGesture.SWIPE_UP -> settings.copy(gestureSwipeUp = action)
        }
        return next.copy(gesturePreset = GesturePreset.CUSTOM)
    }

    /**
     * Canonical stored fields: every swipe holds an action it may do, and the preset matches them (NEW / CLASSIC keep
     * their name only while the three swipes equal that set; a CUSTOM stays CUSTOM, even when it happens to equal one).
     */
    fun sanitize(s: AppSettings): AppSettings {
        val map = resolve(s)
        val preset = when {
            s.gesturePreset == GesturePreset.CUSTOM -> GesturePreset.CUSTOM
            detectPreset(map) == s.gesturePreset -> s.gesturePreset
            else -> GesturePreset.CUSTOM
        }
        return s.copy(
            gesturePreset = preset,
            gestureSwipeRight = map.getValue(BarGesture.SWIPE_RIGHT),
            gestureSwipeLeft = map.getValue(BarGesture.SWIPE_LEFT),
            gestureSwipeUp = map.getValue(BarGesture.SWIPE_UP),
        )
    }
}

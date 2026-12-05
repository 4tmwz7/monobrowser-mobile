package com.voluene.monobrowser.ui.common

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.waterfall
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

/** Width of the app's window (not the display: split screen, pop-up and DeX windows count as their own size). */
enum class WidthClass { COMPACT, MEDIUM, EXPANDED, LARGE, EXTRA_LARGE }

/** Height of the app's window: COMPACT is a phone in landscape, EXPANDED a tablet / DeX window. */
enum class HeightClass { COMPACT, MEDIUM, EXPANDED }

/**
 * The window's size class and what follows from it for every surface of the app. Pure (no Android), so the
 * breakpoints are unit-tested; [rememberWindowClass] builds it from the current configuration.
 *
 * Breakpoints (dp): width <600 compact (phones, Fold cover), <840 medium (Fold unfolded, small tablets,
 * phone landscape), <1200 expanded (tablet landscape), <1600 large, else extra large (DeX on a monitor).
 * Height: <480 compact, <900 medium, else expanded. A large [fontScale] makes text-heavy grids one step narrower.
 */
data class WindowClass(val widthDp: Int, val heightDp: Int, val fontScale: Float = 1f) {
    val width: WidthClass = widthClass(widthDp)
    val height: HeightClass = heightClass(heightDp)

    /** Large system font ("Large"/"Largest" in One UI): grids get fewer, wider cells. */
    val largeFont: Boolean get() = fontScale >= LARGE_FONT

    /**
     * Most buttons beside the address field. Above [CHROME_MAX_FONT_SCALE] the bar's text stops growing, so on a
     * narrow window optional buttons give way to a readable address instead of the host shrinking to "en.…".
     */
    val barMaxButtons: Int get() = when {
        fontScale <= CHROME_MAX_FONT_SCALE -> Int.MAX_VALUE
        widthDp < 480 -> 2
        widthDp < 600 -> 4
        else -> Int.MAX_VALUE
    }

    /** Dialogs: a readable card, never a strip across a monitor. */
    val dialogMaxWidthDp: Int get() = when (width) {
        WidthClass.COMPACT, WidthClass.MEDIUM -> 480
        WidthClass.EXPANDED -> 520
        else -> 560
    }

    /** Bottom sheets (menus, site info): full width on phones, a centred panel elsewhere. */
    val sheetMaxWidthDp: Int get() = when (width) {
        WidthClass.COMPACT -> UNBOUNDED
        WidthClass.MEDIUM -> 640
        else -> 720
    }

    /** The link preview sheet: wider than a menu (it shows a page). */
    val glanceMaxWidthDp: Int get() = when (width) {
        WidthClass.COMPACT -> UNBOUNDED
        WidthClass.MEDIUM -> 720
        WidthClass.EXPANDED -> 840
        else -> 900
    }

    /** Share of the window's height the link preview takes: a sheet, not a page, where there is room. */
    val glanceHeightFraction: Float get() = when {
        height == HeightClass.COMPACT -> 0.92f // phone landscape: every row counts
        width == WidthClass.EXTRA_LARGE -> 0.65f
        width >= WidthClass.EXPANDED || height == HeightClass.EXPANDED -> 0.72f
        else -> 0.85f
    }

    /** Text columns of full-screen pages (settings, lists, onboarding, notes). */
    val contentMaxWidthDp: Int get() = when (width) {
        WidthClass.COMPACT -> UNBOUNDED
        WidthClass.MEDIUM, WidthClass.EXPANDED -> 720
        WidthClass.LARGE -> 840
        WidthClass.EXTRA_LARGE -> 960
    }

    /** Reading column (reader view, note preview): about 70 characters a line. */
    val readingMaxWidthDp: Int get() = 720

    /** Columns of the main menu's tile grid (its sheet is capped, so cells stay about 110-140 dp wide). */
    val menuColumns: Int get() {
        val base = when (width) {
            WidthClass.COMPACT -> 4
            WidthClass.MEDIUM, WidthClass.EXPANDED -> 5
            else -> 6
        }
        // Tiles are 2-line labels: with a large font on a narrow window, 3 wide ones beat 4 clipped ones.
        val narrow = widthDp < 400 && largeFont
        return if (narrow) base - 1 else base
    }

    /** Columns of the tab grid: cards of about 170-240 dp, 2 on any phone, up to 8 on a monitor. */
    val tabColumns: Int get() {
        val min = (TAB_CARD_MIN_DP * fontScale.coerceIn(1f, 1.5f)).toInt()
        return ((widthDp - 16) / min).coerceIn(2, 8)
    }

    /** Width / height of a tab card: portrait like a phone page, landscape when the window is short. */
    val tabCardRatio: Float get() = when (height) {
        HeightClass.COMPACT -> 1.15f
        else -> if (widthDp > heightDp) 0.85f else 0.72f
    }

    /** Tiles per row on the start page (its column is capped at 640 dp). */
    val startTileColumns: Int get() = when {
        width == WidthClass.COMPACT && widthDp < 360 && largeFont -> 3
        width == WidthClass.COMPACT -> 4
        else -> 6
    }

    /** The address bar's row on wide windows (the bar's background stays full width). */
    val barMaxWidthDp: Int get() = when (width) {
        WidthClass.COMPACT, WidthClass.MEDIUM -> UNBOUNDED
        WidthClass.EXPANDED -> 840
        WidthClass.LARGE -> 960
        WidthClass.EXTRA_LARGE -> 1024
    }

    /** The space either side of the address bar's centred row (0 where the row fills the window). */
    val barSideInsetDp: Int get() = if (barMaxWidthDp >= widthDp) 0 else (widthDp - barMaxWidthDp) / 2

    /**
     * Wide, not-short windows (DeX, tablets, an unfolded Fold held sideways): the browser menu offers the page zoom
     * control there - a mouse and keyboard are likely, and the pinch gesture is not. A phone in landscape (short) and
     * every phone in portrait keep the plain menu; Ctrl+= / Ctrl+- / Ctrl+0 and the text size dialog work everywhere.
     */
    val menuZoomControl: Boolean get() = width >= WidthClass.EXPANDED && height != HeightClass.COMPACT

    /**
     * The menus that belong to a control in the toolbar (main menu, site information, address and history menus) hang
     * from the bar instead of rising from the bottom edge when the toolbar is at the top of a wide, not short window
     * (a monitor is ~1000 dp tall: the bottom edge is a long way from the bar). Phones and a toolbar at the bottom: no change.
     */
    fun sheetsAtTop(toolbarTop: Boolean): Boolean = toolbarTop && width >= WidthClass.EXPANDED && height != HeightClass.COMPACT

    /**
     * Two tabs side by side fit: at least 720 x 420 dp (two panes of 320 dp and a divider; DeX, tablets, an unfolded
     * foldable). Below it a split stays remembered but only the focused pane is shown (suspended, not closed).
     */
    val supportsSplit: Boolean get() = isSplitSupported(widthDp, heightDp)

    /**
     * A window where a mouse is likely and a menu can open at the pointer (DeX, a tablet, an unfolded Fold held sideways):
     * right-click menus of the page and of tabs are compact pop-ups there instead of bottom sheets. Phones never.
     */
    val pointerMenus: Boolean get() = isPointerMenus(widthDp, heightDp)

    /** Settings as a list of categories beside the open one. */
    val twoPaneSettings: Boolean get() = width >= WidthClass.EXPANDED

    /**
     * A wide landscape window (DeX, monitor, tablet, unfolded Fold held sideways), but not a phone in landscape: the
     * start page shows two panes (replacing the address bar) and the "automatic" toolbar sits on top.
     */
    val startTwoPane: Boolean get() = isStartTwoPane(widthDp, heightDp)

    companion object {
        /** No cap: the surface takes the window's width. */
        const val UNBOUNDED = Int.MAX_VALUE
        const val LARGE_FONT = 1.3f
        const val TAB_CARD_MIN_DP = 170

        /** At least 840 dp wide, wider than tall and at least 480 dp tall (a phone in landscape is not). */
        fun isStartTwoPane(widthDp: Int, heightDp: Int): Boolean = widthDp >= 840 && widthDp > heightDp && heightDp >= 480

        fun isPointerMenus(widthDp: Int, heightDp: Int): Boolean = widthDp >= 840 && heightDp >= 480

        fun isSplitSupported(widthDp: Int, heightDp: Int): Boolean =
            widthDp >= com.voluene.monobrowser.browser.SplitOps.MIN_WIDTH_DP && heightDp >= com.voluene.monobrowser.browser.SplitOps.MIN_HEIGHT_DP

        fun widthClass(widthDp: Int): WidthClass = when {
            widthDp < 600 -> WidthClass.COMPACT
            widthDp < 840 -> WidthClass.MEDIUM
            widthDp < 1200 -> WidthClass.EXPANDED
            widthDp < 1600 -> WidthClass.LARGE
            else -> WidthClass.EXTRA_LARGE
        }

        fun heightClass(heightDp: Int): HeightClass = when {
            heightDp < 480 -> HeightClass.COMPACT
            heightDp < 900 -> HeightClass.MEDIUM
            else -> HeightClass.EXPANDED
        }
    }
}

/**
 * The current window's class. `screenWidthDp` / `screenHeightDp` are the app window's size (split screen, pop-up
 * window and DeX included), and the Activity is not recreated on resize/fold (configChanges), so this re-reads them.
 */
@Composable
fun rememberWindowClass(): WindowClass {
    val c = LocalConfiguration.current
    return remember(c.screenWidthDp, c.screenHeightDp, c.fontScale) { WindowClass(c.screenWidthDp, c.screenHeightDp, c.fontScale) }
}

/**
 * Whether the address bar sits on top for this window: always for TOP, never for BOTTOM, and for AUTO on wide
 * landscape windows ([WindowClass.startTwoPane]). The one place that resolves the setting.
 */
fun com.voluene.monobrowser.settings.ToolbarPosition.isTop(window: WindowClass): Boolean = when (this) {
    com.voluene.monobrowser.settings.ToolbarPosition.TOP -> true
    com.voluene.monobrowser.settings.ToolbarPosition.BOTTOM -> false
    com.voluene.monobrowser.settings.ToolbarPosition.AUTO -> window.startTwoPane
}

/** Full width up to [maxDp] (use with a centring parent, e.g. `align(...Center)` or `contentAlignment`). */
fun Modifier.maxWidth(maxDp: Int): Modifier =
    if (maxDp == WindowClass.UNBOUNDED) fillMaxWidth() else widthIn(max = maxDp.dp).fillMaxWidth()

/**
 * Keeps content out of a display cutout (notch / camera hole) and curved "waterfall" edges at the sides, i.e. in
 * landscape. `enableEdgeToEdge()` lets the window reach into the cutout, and the status bar inset is 0 there.
 */
@Composable
fun Modifier.cutoutPadding(): Modifier =
    windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.waterfall).only(WindowInsetsSides.Horizontal))

/**
 * Side insets of a full-screen page in landscape: the display cutout / waterfall edges and a side (3-button)
 * navigation bar, horizontal only. Apply to the content rows, not to full-width backgrounds and hairlines.
 */
val WindowInsets.Companion.sideSafe: WindowInsets
    @Composable get() = displayCutout.union(waterfall).union(navigationBars).only(WindowInsetsSides.Horizontal)

/**
 * [size] for tight chrome (toolbar, menu tiles): follows the system font scale up to [maxScale], then stops, so a
 * "Largest" font still fits whole words into a fixed grid cell instead of breaking them mid-word. Body text is
 * never capped.
 */
@Composable
fun cappedSp(size: Float, maxScale: Float = CHROME_MAX_FONT_SCALE): androidx.compose.ui.unit.TextUnit {
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    return androidx.compose.ui.unit.TextUnit(if (scale > maxScale) size * maxScale / scale else size, androidx.compose.ui.unit.TextUnitType.Sp)
}

/** Line height to go with [cappedSp]: without it a `Text` keeps the theme's uncapped line height (48 dp at 2.0). */
@Composable
fun cappedLineHeight(size: Float, maxScale: Float = CHROME_MAX_FONT_SCALE): androidx.compose.ui.unit.TextUnit =
    cappedSp(size * CHROME_LINE_HEIGHT, maxScale)

const val CHROME_MAX_FONT_SCALE = 1.5f
private const val CHROME_LINE_HEIGHT = 1.3f

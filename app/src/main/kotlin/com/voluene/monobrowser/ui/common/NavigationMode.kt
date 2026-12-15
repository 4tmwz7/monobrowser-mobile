package com.voluene.monobrowser.ui.common

import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection

/** How the user navigates the system: with the gesture from the screen edges, or with the navigation buttons. */
enum class NavigationMode { GESTURES, BUTTONS }

/** The decision behind [rememberNavigationMode]: pure, so it is unit-tested without a window. */
object NavigationModeLogic {
    /** `Settings.Secure.navigation_mode`: 0 = three buttons, 1 = two buttons, 2 = gestures. */
    const val SETTING_NAME = "navigation_mode"
    const val SETTING_GESTURES = 2

    /** First Android version with gesture navigation (10). */
    const val GESTURES_MIN_SDK = 29

    /**
     * Gestures <=> nothing at the bottom edge can be tapped ([tappableBottomPx] = 0: the gesture pill is not a button)
     * and the screen's sides react to the back gesture ([gestureLeftPx] / [gestureRightPx] > 0). Buttons <=> a tappable
     * navigation bar (also a tablet's taskbar). When the insets say nothing (the bars are hidden, the first frame) the
     * system setting [settingValue] decides (null = unknown); with no answer at all the bar is treated as buttons,
     * which is the layout that is safe everywhere.
     */
    fun decide(tappableBottomPx: Int, gestureLeftPx: Int, gestureRightPx: Int, settingValue: Int?, sdkInt: Int = Build.VERSION.SDK_INT): NavigationMode {
        if (sdkInt < GESTURES_MIN_SDK) return NavigationMode.BUTTONS
        if (tappableBottomPx > 0) return NavigationMode.BUTTONS
        if (gestureLeftPx > 0 || gestureRightPx > 0) return NavigationMode.GESTURES
        return when (settingValue) {
            null -> NavigationMode.BUTTONS
            SETTING_GESTURES -> NavigationMode.GESTURES
            else -> NavigationMode.BUTTONS
        }
    }

    /** The system setting, or null when the device has none. */
    fun readSetting(context: android.content.Context): Int? =
        runCatching { Settings.Secure.getInt(context.contentResolver, SETTING_NAME, -1) }.getOrDefault(-1).takeIf { it >= 0 }
}

/**
 * The system navigation mode, live: follows the window insets (a tappable bar at the bottom, or the gesture areas at
 * the sides) and the system setting as a fallback, so it changes when the user switches the mode while the app is open.
 */
@Composable
fun rememberNavigationMode(): NavigationMode {
    val context = LocalContext.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    var setting by remember { mutableStateOf(NavigationModeLogic.readSetting(context)) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                setting = NavigationModeLogic.readSetting(context)
            }
        }
        val resolver = context.contentResolver
        runCatching { resolver.registerContentObserver(Settings.Secure.getUriFor(NavigationModeLogic.SETTING_NAME), false, observer) }
        onDispose { runCatching { resolver.unregisterContentObserver(observer) } }
    }
    // The insets are state: reading them here recomposes this function when the bar or the gesture areas change.
    val tappableBottom = WindowInsets.tappableElement.getBottom(density)
    val gestures = WindowInsets.systemGestures
    val left = gestures.getLeft(density, layoutDirection)
    val right = gestures.getRight(density, layoutDirection)
    return NavigationModeLogic.decide(tappableBottom, left, right, setting)
}

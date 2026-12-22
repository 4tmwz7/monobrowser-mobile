package com.voluene.monobrowser.ui.theme

import android.os.Build
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.voluene.monobrowser.settings.UiStyle
import com.voluene.monobrowser.ui.common.Motion

/**
 * Motion of one [UiStyle]: MONO keeps the app's original values ([Motion]); MATERIAL is springier and a little slower.
 * Everything that animates a modal (dialog, sheet, page) reads these instead of [Motion] directly.
 */
@Immutable
class UiMotion(
    /** Sheets and pages sliding in. */
    val slideSpring: FiniteAnimationSpec<IntOffset>,
    /** Dialogs and zooming pages. */
    val scaleSpring: FiniteAnimationSpec<Float>,
    /** Settling back after a cancelled gesture. */
    val settleSpring: FiniteAnimationSpec<Float>,
    /** Switch thumbs and other small toggles. */
    val toggleSpring: FiniteAnimationSpec<Float>,
    /** Rows of a list closing a gap, a level of a hierarchy sliding in. */
    val moveSpring: FiniteAnimationSpec<IntOffset>,
    /** Dependent settings unfolding. */
    val sizeSpring: FiniteAnimationSpec<IntSize>,
    /** The fill that slides to the selected chip. */
    val selectSpring: FiniteAnimationSpec<Float>,
    val enterMs: Int,
    val exitMs: Int,
    val fadeInMs: Int,
    val fadeOutMs: Int,
    /** Scale a dialog starts from when it pops in. */
    val dialogInitialScale: Float,
) {
    fun <T> enterTween(duration: Int = enterMs, delay: Int = 0) = tween<T>(duration, delay, Motion.EmphasizedDecelerate)
    fun <T> exitTween(duration: Int = exitMs) = tween<T>(duration, easing = Motion.EmphasizedAccelerate)

    companion object {
        /** The original motion of the app. */
        val Mono = UiMotion(
            slideSpring = Motion.slideSpring,
            scaleSpring = Motion.scaleSpring,
            settleSpring = Motion.settleSpring,
            toggleSpring = spring(dampingRatio = 0.7f, stiffness = 700f),
            moveSpring = spring(dampingRatio = 1f, stiffness = 900f, visibilityThreshold = IntOffset.VisibilityThreshold),
            sizeSpring = spring(dampingRatio = 1f, stiffness = 900f, visibilityThreshold = IntSize.VisibilityThreshold),
            selectSpring = spring(dampingRatio = 1f, stiffness = 900f),
            enterMs = Motion.ENTER_MS,
            exitMs = Motion.EXIT_MS,
            fadeInMs = Motion.FADE_IN_MS,
            fadeOutMs = Motion.FADE_OUT_MS,
            dialogInitialScale = 0.86f,
        )

        /** Springy and soft: a visible but gentle overshoot, longer fades. */
        val Material = UiMotion(
            slideSpring = spring(dampingRatio = 0.8f, stiffness = 320f),
            scaleSpring = spring(dampingRatio = 0.65f, stiffness = 380f),
            settleSpring = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessLow),
            toggleSpring = spring(dampingRatio = 0.6f, stiffness = 500f),
            moveSpring = spring(dampingRatio = 0.85f, stiffness = 600f, visibilityThreshold = IntOffset.VisibilityThreshold),
            sizeSpring = spring(dampingRatio = 1f, stiffness = 700f, visibilityThreshold = IntSize.VisibilityThreshold),
            selectSpring = spring(dampingRatio = 0.8f, stiffness = 600f),
            enterMs = 420,
            exitMs = 260,
            fadeInMs = 240,
            fadeOutMs = 180,
            dialogInitialScale = 0.8f,
        )
    }
}

/**
 * Everything a component needs to know to look like the chosen [UiStyle]. Provided by `MonoTheme` as [LocalUiTokens];
 * MONO is the original look (nothing rounded unless "Corner rounding" is above 0, no shadows, hairlines everywhere).
 */
@Immutable
class UiTokens(
    val style: UiStyle,
    /** Surfaces have rounded corners (MATERIAL always; MONO only with "Corner rounding" above 0). */
    val rounded: Boolean,
    /** The page behind a sidebar / menu / sheet is blurred (MATERIAL on Android 12+; elsewhere the scrim alone dims it). */
    val blur: Boolean,
    val blurRadius: Dp,
    /** Opacity of the black veil behind modals, at full progress. */
    val scrimAlpha: Float,
    /** Shadow of floating surfaces (dialogs, sheets, the floating bar); 0 = flat. */
    val elevation: Dp,
    /** Hairlines between rows and borders around surfaces. */
    val dividers: Boolean,
    val motion: UiMotion,
) {
    val isMaterial: Boolean get() = style == UiStyle.MATERIAL

    /** Black veil of [progress] (0..1) of the full [scrimAlpha]. */
    fun scrimColor(progress: Float = 1f): Color = Color.Black.copy(alpha = scrimAlpha * progress.coerceIn(0f, 1f))

    /**
     * Fill of a raised surface (dialog, sheet, button): the theme's background in MONO; in MATERIAL a faint tone of the
     * text colour on it, so a surface stays visible without a border (light: slightly grey, dark: slightly lighter).
     */
    fun surface(scheme: ColorScheme): Color = if (isMaterial) lerp(scheme.background, scheme.onBackground, 0.07f) else scheme.background

    /** Fill of a secondary (outlined in MONO) button: the surface in MATERIAL, the background in MONO. */
    fun secondaryFill(scheme: ColorScheme): Color = if (isMaterial) lerp(scheme.background, scheme.onBackground, 0.1f) else scheme.background

    companion object {
        const val BLUR_MIN_SDK = Build.VERSION_CODES.S

        /** The original look, rectangular. */
        val Mono = create(UiStyle.MONO, cornerRounding = 0, sdkInt = 0)

        /** Blur radius at 100 % "Blur" (the default 50 % gives the 20 dp the style always had). */
        val MAX_BLUR = 40.dp

        /**
         * Pure: the tokens of [style]; [cornerRounding] (0..100 %) is the MONO option, [blurStrength] (0..100 %) the
         * MATERIAL one; [sdkInt] decides whether blur is possible at all.
         */
        fun create(
            style: UiStyle, cornerRounding: Int, sdkInt: Int,
            blurStrength: Int = com.voluene.monobrowser.settings.AppSettings.DEFAULT_BLUR_STRENGTH,
        ): UiTokens = when (style) {
            UiStyle.MONO -> UiTokens(
                style = style, rounded = cornerRounding > 0, blur = false, blurRadius = 0.dp, scrimAlpha = 0.55f,
                elevation = 0.dp, dividers = true, motion = UiMotion.Mono,
            )
            UiStyle.MATERIAL -> {
                val strength = blurStrength.coerceIn(0, 100)
                val blur = sdkInt >= BLUR_MIN_SDK && strength > 0
                UiTokens(
                    style = style, rounded = true, blur = blur, blurRadius = if (blur) MAX_BLUR * (strength / 100f) else 0.dp,
                    // Without blur the veil alone has to separate the modal from the page.
                    scrimAlpha = if (blur) 0.32f else 0.5f,
                    elevation = 8.dp, dividers = false, motion = UiMotion.Material,
                )
            }
        }
    }
}

val LocalUiTokens = staticCompositionLocalOf { UiTokens.Mono }

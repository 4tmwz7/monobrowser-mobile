package com.voluene.monobrowser.ui.theme

import android.view.View
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.voluene.monobrowser.ui.common.ConcentricCorners

/** How big the surface is, which decides how much of the screen's corner radius it takes. */
enum class ShapeSize {
    /** Checkboxes, small marks, chips, 18-44 dp boxes. */
    Small,

    /** Buttons, text fields, address bar, start page tiles, menu tiles. */
    Medium,

    /** Dialogs, sheets, menus, cards of the tab grid. */
    Container,
}

/**
 * Corner radii of the "Rounded corners" setting, derived from the phone's screen corner radius. Pure and unit-tested.
 * Off (the default) = every radius is 0 and the UI is strictly rectangular.
 */
object CornerMath {
    /** Used when the device reports no rounded corners (or below Android 12): gives a 16 dp container radius. */
    const val FALLBACK_SCREEN_DP = 40f

    /** A dialog / sheet container sits about this far from the screen edge (its outer padding). */
    const val CONTAINER_INSET_DP = 24f

    fun baseDp(screenRadiusDp: Float?): Float = screenRadiusDp?.takeIf { it > 0f } ?: FALLBACK_SCREEN_DP

    /** Concentric with the screen corner: screen radius minus the distance from the edge. */
    fun containerDp(screenRadiusDp: Float?, insetDp: Float = CONTAINER_INSET_DP): Float =
        (baseDp(screenRadiusDp) - insetDp).coerceIn(12f, 28f)

    fun mediumDp(screenRadiusDp: Float?): Float = (baseDp(screenRadiusDp) * 0.3f).coerceIn(8f, 14f)

    fun smallDp(screenRadiusDp: Float?): Float = (baseDp(screenRadiusDp) * 0.1f).coerceIn(2f, 5f)

    fun dp(size: ShapeSize, screenRadiusDp: Float?): Float = when (size) {
        ShapeSize.Small -> smallDp(screenRadiusDp)
        ShapeSize.Medium -> mediumDp(screenRadiusDp)
        ShapeSize.Container -> containerDp(screenRadiusDp)
    }

    /** The largest corner radius (px) the window reports, in dp; null when none (square screen or Android < 12). */
    fun screenRadiusDp(view: View, density: Float): Float? {
        val px = ConcentricCorners.displayCorners(view).filterNotNull().maxOfOrNull { it.radius } ?: return null
        return (px / density).takeIf { it > 0f }
    }
}

/**
 * The corner tokens in effect: use them instead of `RectangleShape` for surfaces the user may want rounded.
 * [material] (the MATERIAL style) = clearly rounded corners of fixed size ([MATERIAL_SMALL_DP] / [MATERIAL_MEDIUM_DP] /
 * [MATERIAL_CONTAINER_DP]), not derived from the screen's corners. Otherwise the radii follow the screen's corners
 * ([CornerMath]) times [scale] (the "Corner rounding" amount: 1 = 50 %, 2 = 100 %).
 */
@Immutable
class MonoShapes(val rounded: Boolean, val screenRadiusDp: Float? = null, val material: Boolean = false, val scale: Float = 1f) {
    fun radius(size: ShapeSize): Dp = when {
        !rounded -> 0.dp
        material -> when (size) {
            ShapeSize.Small -> MATERIAL_SMALL_DP.dp
            ShapeSize.Medium -> MATERIAL_MEDIUM_DP.dp
            ShapeSize.Container -> MATERIAL_CONTAINER_DP.dp
        }
        else -> (CornerMath.dp(size, screenRadiusDp) * scale).dp
    }

    fun shape(size: ShapeSize): Shape = if (rounded) RoundedCornerShape(radius(size)) else RectangleShape

    val small: Shape get() = shape(ShapeSize.Small)
    val medium: Shape get() = shape(ShapeSize.Medium)
    val container: Shape get() = shape(ShapeSize.Container)

    override fun equals(other: Any?) =
        other is MonoShapes && other.rounded == rounded && other.screenRadiusDp == screenRadiusDp && other.material == material &&
            other.scale == scale
    override fun hashCode() = 31 * (31 * (31 * rounded.hashCode() + (screenRadiusDp?.hashCode() ?: 0)) + material.hashCode()) + scale.hashCode()

    companion object {
        const val MATERIAL_SMALL_DP = 12f
        const val MATERIAL_MEDIUM_DP = 20f
        const val MATERIAL_CONTAINER_DP = 28f
        val Square = MonoShapes(rounded = false)

        /** The radius scale of a "Corner rounding" amount (0..100 %): 50 % = the screen-matched radii, 100 % = twice those. */
        fun scaleOf(cornerRounding: Int): Float = cornerRounding.coerceIn(0, 100) / 50f
    }
}

val LocalMonoShapes = staticCompositionLocalOf { MonoShapes.Square }

/** `MonoShape.medium` etc. in a composable: the shape for the current setting (a rectangle when rounding is off). */
object MonoShape {
    val small: Shape @Composable get() = LocalMonoShapes.current.small
    val medium: Shape @Composable get() = LocalMonoShapes.current.medium
    val container: Shape @Composable get() = LocalMonoShapes.current.container
    @Composable
    fun of(size: ShapeSize): Shape = LocalMonoShapes.current.shape(size)
}

/** Provides [MonoShapes] for the setting; the screen corner radius is read from the window and follows it live. */
@Composable
internal fun rememberMonoShapes(rounded: Boolean, material: Boolean = false, scale: Float = 1f): MonoShapes {
    val view = LocalView.current
    val density = LocalDensity.current.density
    var screenDp by remember { mutableStateOf<Float?>(null) }
    if (rounded) {
        DisposableEffect(view, density) {
            fun read() {
                val next = CornerMath.screenRadiusDp(view, density)
                if (next != screenDp) screenDp = next
            }
            read()
            val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> read() }
            view.addOnLayoutChangeListener(listener)
            onDispose { view.removeOnLayoutChangeListener(listener) }
        }
    }
    return remember(rounded, screenDp, material, scale) { MonoShapes(rounded, if (rounded) screenDp else null, material, scale) }
}

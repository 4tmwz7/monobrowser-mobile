package com.voluene.monobrowser.ui.onboarding

import com.voluene.monobrowser.settings.GesturePreset

/** What the gesture demo shows happening on the miniature. */
enum class DemoEffect {
    /** The tab list slides in from the left over a dimmed page. */
    SIDEBAR,

    /** A fresh start page rises with the bar over the old page. */
    NEW_TAB,

    /** The previously used tab replaces the page. */
    PREVIOUS_TAB,

    /** The page slides sideways to the neighbouring tab. */
    NEIGHBOUR,

    /** All tabs appear as a grid. */
    TAB_GRID,
}

/** One demo move: the swipe [direction] on the bar and its [effect]. */
data class DemoMove(val direction: TipDirection, val effect: DemoEffect)

/** The state of the demo at one instant, all positions as fractions of the miniature's width / height. */
data class DemoFrame(
    /** Which move of the loop this is (0..[GestureDemoMath.MOVES]-1). */
    val move: Int,
    val effect: DemoEffect,
    val direction: TipDirection,
    /** How far the effect has come, 0..1. */
    val effectProgress: Float,
    val fingerX: Float,
    val fingerY: Float,
    /** 0 = hidden, 1 = fully visible. */
    val fingerAlpha: Float,
)

/** Timeline of the animated gesture demo: pure, so the choreography is unit-tested. */
object GestureDemoMath {
    const val MOVES = 3

    /** How far a vertical swipe travels, as a fraction of the miniature's height. */
    const val VERTICAL_TRAVEL = 0.34f
    private const val SIDE_FROM = 0.2f
    private const val SIDE_TO = 0.8f

    // Segments of one move (fractions of its duration).
    private const val APPEAR_END = 0.10f
    private const val MOVE_END = 0.50f
    private const val FADE_START = 0.58f
    private const val FADE_END = 0.68f
    private const val RETURN_START = 0.80f

    /** The moves a preset demonstrates, in the order the gesture list names them (right, left, vertical). CUSTOM shows NEW. */
    fun moves(preset: GesturePreset, barAtTop: Boolean): List<DemoMove> {
        val up = if (barAtTop) TipDirection.DOWN else TipDirection.UP
        return if (preset == GesturePreset.CLASSIC) listOf(
            DemoMove(TipDirection.RIGHT, DemoEffect.NEIGHBOUR),
            DemoMove(TipDirection.LEFT, DemoEffect.NEIGHBOUR),
            DemoMove(up, DemoEffect.TAB_GRID),
        ) else listOf(
            DemoMove(TipDirection.RIGHT, DemoEffect.SIDEBAR),
            DemoMove(TipDirection.LEFT, DemoEffect.PREVIOUS_TAB),
            DemoMove(up, DemoEffect.NEW_TAB),
        )
    }

    fun smooth(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    /**
     * The demo at time [t] of the endless loop (any non-negative float; one move per unit). [barCenterY] is where the bar
     * is, as a fraction of the height (see [MiniLayout.barCenterY]); the finger starts there.
     */
    fun frame(t: Float, preset: GesturePreset, barAtTop: Boolean, barCenterY: Float): DemoFrame {
        val loop = ((t % MOVES) + MOVES) % MOVES
        val index = loop.toInt().coerceIn(0, MOVES - 1)
        val s = (loop - index).coerceIn(0f, 1f)
        val move = moves(preset, barAtTop)[index]

        val m = smooth((s - APPEAR_END) / (MOVE_END - APPEAR_END))
        val effect = when {
            s < MOVE_END -> m
            s < RETURN_START -> 1f
            else -> 1f - smooth((s - RETURN_START) / (1f - RETURN_START))
        }
        val alpha = when {
            s < APPEAR_END -> s / APPEAR_END
            s < FADE_START -> 1f
            s < FADE_END -> 1f - (s - FADE_START) / (FADE_END - FADE_START)
            else -> 0f
        }
        val vertical = if (barAtTop) VERTICAL_TRAVEL else -VERTICAL_TRAVEL
        val x: Float
        val y: Float
        when (move.direction) {
            TipDirection.RIGHT -> { x = SIDE_FROM + (SIDE_TO - SIDE_FROM) * m; y = barCenterY }
            TipDirection.LEFT -> { x = SIDE_TO - (SIDE_TO - SIDE_FROM) * m; y = barCenterY }
            TipDirection.UP, TipDirection.DOWN -> { x = 0.5f; y = barCenterY + vertical * m }
        }
        return DemoFrame(index, move.effect, move.direction, effect, x, y, alpha)
    }
}

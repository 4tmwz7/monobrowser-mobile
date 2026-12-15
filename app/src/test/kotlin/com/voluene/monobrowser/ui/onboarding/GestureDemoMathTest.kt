package com.voluene.monobrowser.ui.onboarding

import com.voluene.monobrowser.settings.GesturePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureDemoMathTest {
    private val barY = 0.9f

    private fun frame(t: Float, preset: GesturePreset = GesturePreset.NEW, top: Boolean = false, y: Float = barY) =
        GestureDemoMath.frame(t, preset, top, y)

    @Test fun eachPresetShowsThreeMovesInTheOrderOfTheList() {
        assertEquals(
            listOf(DemoEffect.SIDEBAR, DemoEffect.PREVIOUS_TAB, DemoEffect.NEW_TAB),
            GestureDemoMath.moves(GesturePreset.NEW, false).map { it.effect },
        )
        assertEquals(
            listOf(DemoEffect.NEIGHBOUR, DemoEffect.NEIGHBOUR, DemoEffect.TAB_GRID),
            GestureDemoMath.moves(GesturePreset.CLASSIC, false).map { it.effect },
        )
        assertEquals(GestureDemoMath.moves(GesturePreset.NEW, false), GestureDemoMath.moves(GesturePreset.CUSTOM, false))
        assertEquals(GestureDemoMath.MOVES, GestureDemoMath.moves(GesturePreset.NEW, false).size)
    }

    @Test fun theVerticalMoveGoesDownWithABarOnTop() {
        assertEquals(TipDirection.UP, GestureDemoMath.moves(GesturePreset.NEW, false).last().direction)
        assertEquals(TipDirection.DOWN, GestureDemoMath.moves(GesturePreset.NEW, true).last().direction)
    }

    @Test fun theLoopAdvancesOneMovePerUnit() {
        assertEquals(0, frame(0.5f).move)
        assertEquals(1, frame(1.5f).move)
        assertEquals(2, frame(2.99f).move)
        assertEquals(0, frame(3.2f).move)
        assertEquals(1, frame(-1.5f).move)
    }

    @Test fun aMoveStartsAndEndsAtRestWithoutAFinger() {
        for (i in 0 until GestureDemoMath.MOVES) {
            val start = frame(i + 0f)
            assertEquals(0f, start.effectProgress, 0f)
            assertEquals(0f, start.fingerAlpha, 0f)
            val end = frame(i + 0.999f)
            assertTrue(end.effectProgress < 0.01f)
            assertEquals(0f, end.fingerAlpha, 0f)
        }
    }

    @Test fun theEffectIsFullyShownWhileHolding() {
        val held = frame(0.65f)
        assertEquals(1f, held.effectProgress, 0f)
    }

    @Test fun theEffectFollowsTheFingerWhileItMoves() {
        val a = frame(0.2f)
        val b = frame(0.35f)
        assertTrue(b.effectProgress > a.effectProgress)
        assertTrue(b.fingerX > a.fingerX) // move 0 swipes right
        assertEquals(barY, a.fingerY, 0f)
    }

    @Test fun aLeftSwipeMovesTheFingerLeft() {
        val a = frame(1.2f)
        val b = frame(1.35f)
        assertTrue(b.fingerX < a.fingerX)
    }

    @Test fun anUpSwipeMovesTowardsThePageFromTheBar() {
        val bottom = frame(2.4f)
        assertTrue(bottom.fingerY < barY)
        assertEquals(0.5f, bottom.fingerX, 0f)
        val top = frame(2.4f, top = true, y = 0.1f)
        assertTrue(top.fingerY > 0.1f)
    }

    @Test fun theFingerFadesInAndOut() {
        assertTrue(frame(0.05f).fingerAlpha in 0.01f..0.99f)
        assertEquals(1f, frame(0.3f).fingerAlpha, 0f)
        assertEquals(0f, frame(0.9f).fingerAlpha, 0f)
    }

    @Test fun smoothIsClampedAndMonotonic() {
        assertEquals(0f, GestureDemoMath.smooth(-1f), 0f)
        assertEquals(1f, GestureDemoMath.smooth(2f), 0f)
        assertTrue(GestureDemoMath.smooth(0.7f) > GestureDemoMath.smooth(0.3f))
    }
}

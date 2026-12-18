package com.voluene.monobrowser.ui.theme

import androidx.compose.ui.unit.dp
import com.voluene.monobrowser.settings.UiStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UiTokensTest {
    @Test fun monoKeepsTheOriginalLook() {
        val t = UiTokens.create(UiStyle.MONO, cornerRounding = 0, sdkInt = 35)
        assertFalse(t.rounded)
        assertFalse(t.blur)
        assertEquals(0.dp, t.blurRadius)
        assertEquals(0.dp, t.elevation)
        assertEquals(0.55f, t.scrimAlpha, 0f)
        assertTrue(t.dividers)
        assertFalse(t.isMaterial)
        assertTrue(t.motion === UiMotion.Mono)
        assertEquals(0.86f, t.motion.dialogInitialScale, 0f)
    }

    @Test fun monoRoundingFollowsTheOption() {
        assertTrue(UiTokens.create(UiStyle.MONO, cornerRounding = 1, sdkInt = 35).rounded)
        assertFalse(UiTokens.create(UiStyle.MONO, cornerRounding = 0, sdkInt = 35).rounded)
    }

    @Test fun materialIsAlwaysRoundedWithShadowsAndNoDividers() {
        for (rounded in listOf(0, 100)) {
            val t = UiTokens.create(UiStyle.MATERIAL, rounded, sdkInt = 35)
            assertTrue(t.rounded)
            assertTrue(t.elevation > 0.dp)
            assertFalse(t.dividers)
            assertTrue(t.isMaterial)
            assertTrue(t.motion === UiMotion.Material)
        }
    }

    @Test fun blurNeedsAndroid12() {
        val on = UiTokens.create(UiStyle.MATERIAL, 0, sdkInt = 31)
        assertTrue(on.blur)
        assertTrue(on.blurRadius > 0.dp)
        val off = UiTokens.create(UiStyle.MATERIAL, 0, sdkInt = 30)
        assertFalse(off.blur)
        assertEquals(0.dp, off.blurRadius)
        // Without blur the veil has to do more of the work.
        assertTrue(off.scrimAlpha > on.scrimAlpha)
        assertFalse(UiTokens.create(UiStyle.MONO, 0, sdkInt = 35).blur)
    }

    @Test fun blurFollowsItsStrength() {
        assertEquals(20.dp, UiTokens.create(UiStyle.MATERIAL, 0, sdkInt = 35).blurRadius) // default 50 %
        assertEquals(UiTokens.MAX_BLUR, UiTokens.create(UiStyle.MATERIAL, 0, sdkInt = 35, blurStrength = 100).blurRadius)
        val none = UiTokens.create(UiStyle.MATERIAL, 0, sdkInt = 35, blurStrength = 0)
        assertFalse(none.blur)
        assertEquals(0.dp, none.blurRadius)
        assertEquals(UiTokens.create(UiStyle.MATERIAL, 0, sdkInt = 30).scrimAlpha, none.scrimAlpha, 0f)
    }

    @Test fun monoRoundingScalesTheRadii() {
        val half = MonoShapes(true, null, scale = MonoShapes.scaleOf(50))
        val full = MonoShapes(true, null, scale = MonoShapes.scaleOf(100))
        assertEquals(CornerMath.containerDp(null).dp, half.radius(ShapeSize.Container))
        assertEquals((CornerMath.containerDp(null) * 2).dp, full.radius(ShapeSize.Container))
        assertEquals(0f, MonoShapes.scaleOf(0), 0f)
        assertNotEquals(half, full)
    }

    @Test fun scrimColorScalesWithProgress() {
        val t = UiTokens.create(UiStyle.MONO, 0, 35)
        assertEquals(0f, t.scrimColor(0f).alpha, 0.001f)
        assertEquals(0.55f, t.scrimColor(1f).alpha, 0.01f)
        assertEquals(0.275f, t.scrimColor(0.5f).alpha, 0.01f)
        assertEquals(0.55f, t.scrimColor(2f).alpha, 0.01f) // clamped
    }

    @Test fun materialMotionIsSlowerThanMono() {
        assertTrue(UiMotion.Material.enterMs > UiMotion.Mono.enterMs)
        assertNotEquals(UiMotion.Mono.dialogInitialScale, UiMotion.Material.dialogInitialScale)
    }

    @Test fun shapesOfMaterialAreFixedAndClearlyRounded() {
        val m = MonoShapes(rounded = true, screenRadiusDp = null, material = true)
        assertEquals(12.dp, m.radius(ShapeSize.Small))
        assertEquals(20.dp, m.radius(ShapeSize.Medium))
        assertEquals(28.dp, m.radius(ShapeSize.Container))
        // The screen's corners do not change them.
        assertEquals(m.radius(ShapeSize.Medium), MonoShapes(true, 55f, true).radius(ShapeSize.Medium))
        // MONO keeps its rule: square without the option, the screen-derived radii with it.
        assertEquals(0.dp, MonoShapes(rounded = false).radius(ShapeSize.Container))
        assertEquals(CornerMath.containerDp(null).dp, MonoShapes(rounded = true).radius(ShapeSize.Container))
        assertNotEquals(MonoShapes(true), MonoShapes(true, null, true))
    }
}

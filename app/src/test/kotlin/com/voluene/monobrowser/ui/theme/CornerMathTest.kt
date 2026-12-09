package com.voluene.monobrowser.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CornerMathTest {
    @Test fun withoutAReportedCornerTheContainerIsSixteenDp() {
        assertEquals(16f, CornerMath.containerDp(null), 0.001f)
        assertEquals(16f, CornerMath.containerDp(0f), 0.001f)
        assertEquals(CornerMath.baseDp(null), CornerMath.baseDp(-3f), 0.001f)
    }

    @Test fun containerIsConcentricWithTheScreenCorner() {
        // 40 dp screen corner, container 24 dp from the edge: 16 dp.
        assertEquals(16f, CornerMath.containerDp(40f), 0.001f)
        assertEquals(26f, CornerMath.containerDp(50f), 0.001f)
        // A container further in the screen needs less rounding.
        assertEquals(12f, CornerMath.containerDp(50f, insetDp = 40f), 0.001f)
        // Clamped: never sharper than 12 dp, never rounder than 28 dp.
        assertEquals(12f, CornerMath.containerDp(30f), 0.001f)
        assertEquals(28f, CornerMath.containerDp(120f), 0.001f)
    }

    @Test fun smallerElementsGetSmallerRadii() {
        for (screen in listOf(null, 20f, 40f, 55f, 80f)) {
            val small = CornerMath.smallDp(screen)
            val medium = CornerMath.mediumDp(screen)
            val container = CornerMath.containerDp(screen)
            assertTrue("$screen: $small < $medium", small < medium)
            assertTrue("$screen: $medium <= $container", medium <= container)
            assertTrue(small in 2f..5f && medium in 8f..14f)
        }
        assertEquals(12f, CornerMath.mediumDp(40f), 0.001f)
        assertEquals(4f, CornerMath.smallDp(40f), 0.001f)
    }

    @Test fun sizesMapToTheirRadius() {
        assertEquals(CornerMath.smallDp(44f), CornerMath.dp(ShapeSize.Small, 44f), 0f)
        assertEquals(CornerMath.mediumDp(44f), CornerMath.dp(ShapeSize.Medium, 44f), 0f)
        assertEquals(CornerMath.containerDp(44f), CornerMath.dp(ShapeSize.Container, 44f), 0f)
    }

    @Test fun offMeansRectangular() {
        val off = MonoShapes(rounded = false, screenRadiusDp = 44f)
        for (size in ShapeSize.entries) assertEquals(0f, off.radius(size).value, 0f)
        assertFalse(MonoShapes.Square.rounded)
        val on = MonoShapes(rounded = true, screenRadiusDp = 44f)
        assertEquals(CornerMath.containerDp(44f), on.radius(ShapeSize.Container).value, 0f)
        assertEquals(on, MonoShapes(rounded = true, screenRadiusDp = 44f))
    }
}

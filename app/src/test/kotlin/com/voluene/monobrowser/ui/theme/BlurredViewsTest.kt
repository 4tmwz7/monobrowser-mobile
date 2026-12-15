package com.voluene.monobrowser.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class BlurredViewsTest {
    private val radius = HashMap<String, Float>()
    private var applied = 0
    private val blurred = BlurredViews<String>(apply = { v, r -> radius[v] = r; applied++ }, clear = { radius.remove(it) })

    @Test fun aViewThatStopsBeingTheTargetIsCleared() {
        blurred.update(listOf("a"), 20f)
        blurred.update(listOf("b"), 20f)
        assertEquals(mapOf("b" to 20f), radius)
        blurred.update(listOf("b"), 0f)
        assertEquals(emptyMap<String, Float>(), radius)
    }

    @Test fun theSameRadiusIsNotAppliedAgain() {
        blurred.update(listOf("a", "b"), 20f)
        blurred.update(listOf("a", "b"), 20f)
        assertEquals(2, applied)
        blurred.update(listOf("a", "b"), 40f)
        assertEquals(4, applied)
        blurred.clearAll()
        assertEquals(emptyMap<String, Float>(), radius)
    }
}

package com.voluene.monobrowser.ui_tests

import android.graphics.Color
import com.voluene.monobrowser.browser.SvgIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SvgIconTest {
    private fun render(svg: String, monochrome: Boolean = false) = SvgIcon.render(svg.toByteArray(), monochrome)
    private fun doc(body: String, attrs: String = """viewBox="0 0 32 32"""") = """<svg xmlns="http://www.w3.org/2000/svg" $attrs>$body</svg>"""

    @Test fun scalesToTheStoredSizeOnTransparency() {
        val icon = render(doc("""<circle cx="16" cy="16" r="16" fill="#ff0000"/>""", """width="32" height="32" viewBox="0 0 32 32""""))!!
        assertEquals(96 to 96, icon.width to icon.height)
        assertEquals(Color.RED, icon.getPixel(48, 48))
        assertEquals(0, Color.alpha(icon.getPixel(1, 1)))
    }

    @Test fun sizeWithoutViewBoxAndOtherShapes() {
        val icon = render(doc("""<rect width="64" height="32" fill="#00ff00"/>""", """width="64" height="32""""))!!
        assertEquals(96 to 48, icon.width to icon.height)
        assertEquals(Color.GREEN, icon.getPixel(90, 45))
        assertNull(render(doc("""<rect width="8" height="8"/>""", "")))
    }

    @Test fun rulesBeforeAColourSchemeQueryStillApply() {
        val icon = render(doc("""<style>rect{fill:#0000ff}@media (prefers-color-scheme: dark){rect{fill:#ffffff}}</style><rect width="32" height="32"/>"""))!!
        assertEquals(Color.BLUE, icon.getPixel(48, 48))
    }

    @Test fun aMaskIconGetsAWhiteSquare() {
        val icon = render(doc("""<rect x="8" y="8" width="16" height="16"/>"""), monochrome = true)!!
        assertEquals(Color.WHITE, icon.getPixel(1, 1))
        assertEquals(Color.BLACK, icon.getPixel(48, 48))
    }

    @Test fun nothingDrawnIsNoIcon() {
        assertNull(render(doc("")))
        assertNull(render(doc("<script>alert(1)</script>")))
    }

    @Test fun aSelfMultiplyingDocumentStops() {
        // 8 levels of 4 references each: 65k rectangles from 33 elements.
        val levels = (1..8).joinToString("") { level -> """<g id="g$level">""" + """<use href="#g${level - 1}"/>""".repeat(4) + "</g>" }
        val bomb = doc("""<defs><rect id="g0" width="1" height="1"/>$levels</defs><use href="#g8"/>""")
        assertTrue(runCatching { render(bomb) }.isFailure)
        // A reference cycle ends in an error too, not in a hang.
        assertTrue(runCatching { render(doc("""<g id="a"><use href="#a"/><use href="#a"/></g>""")) }.getOrNull() == null)
    }
}

package com.voluene.monobrowser.browser

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SvgSafetyTest {
    private fun check(svg: String) = SvgSafety.safeText(svg.toByteArray())
    private fun doc(body: String) = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16">$body</svg>"""

    @Test fun ordinaryIconsPass() {
        assertNotNull(check(doc("""<path d="M0 0h16v16z"/>""")))
        assertNotNull(check("﻿<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE svg PUBLIC \"-//W3C//DTD SVG 1.1//EN\" \"x.dtd\">\n" + doc("")))
        assertNotNull(check(doc("""<style>path{fill:#000}</style><clipPath id="c"><path d="M0 0z"/></clipPath><g clip-path="url(#c)"/>""")))
        // Ignored by the renderer, no reason to refuse.
        assertNotNull(check(doc("<script>alert(1)</script><foreignObject/>")))
    }

    @Test fun whatIsNotSvgOrNotSafeIsRefused() {
        assertNull(check("<html><body>not found</body></html>"))
        assertNull(check("GIF89a"))
        assertNull(SvgSafety.safeText(byteArrayOf(0x1f, 0x8b.toByte(), 8, 1)))
        assertNull(SvgSafety.safeText(doc("").toByteArray(Charsets.UTF_16LE)))
        assertNull(check("<?xml version=\"1.0\" encoding=\"cp037\"?>" + doc("")))
        assertNull(check("""<!DOCTYPE svg [<!ENTITY a "b">]>""" + doc("&a;")))
        assertNull(check(doc("""<image href="data:image/png;base64,AA"/>""")))
        assertNull(check(doc("""<svg:image xlink:href="https://example.com/a.png"/>""")))
        assertNull(check(doc("<style>path{clip-path:url(#c)}</style>")))
        assertNull(check(doc("""<g mask="url(#m)"/>""".repeat(33))))
    }
}

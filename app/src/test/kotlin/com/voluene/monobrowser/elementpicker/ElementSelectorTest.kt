package com.voluene.monobrowser.elementpicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElementSelectorTest {
    private fun node(
        tag: String = "div", id: String? = null, classes: List<String> = emptyList(), attrs: Map<String, String> = emptyMap(),
        nth: Int = 1, same: Int = 1,
    ) = NodeInfo(tag, id, classes, attrs, nth, same)

    @Test fun plainWordsAreNotRandom() {
        listOf("header", "ad-banner", "main-content", "col-md-6", "btn_primary", "sidebar", "h1", "footerLinks", "newsletterPopup", "grid-12", "MuiBox-root", "cookie-consent")
            .forEach { assertFalse(it, ElementSelector.looksRandom(it)) }
    }

    @Test fun generatedNamesAreRandom() {
        listOf(
            "css-1x2y3z", "sc-bdVaJa", "jsx-3892174", "_ngcontent-abc-c12", "ember123", "a1b2c3d4", "e0f1a2b3c4d5", "x7Kq92",
            "svelte-1abcd", "post-12345", ":r1:", "md:flex", "550e8400-e29b-41d4-a716-446655440000", "bdVaJa", "",
            "aB3cD", "Banner_root__aB3cD", "Button_label__x9Ypq",
        ).forEach { assertTrue(it, ElementSelector.looksRandom(it)) }
    }

    @Test fun stableIdWins() {
        val c = ElementSelector.candidates(listOf(node(id = "cookie-banner", classes = listOf("x"))), 0)
        assertEquals("#cookie-banner", c.first())
    }

    @Test fun randomIdIsSkippedForClasses() {
        val c = ElementSelector.candidates(listOf(node(id = "a1b2c3d4", classes = listOf("promo", "css-9x8y7z"))), 0)
        assertEquals("div.promo", c.first())
        assertTrue(c.none { it.contains("a1b2") || it.contains("css-") })
    }

    @Test fun dataAttributesAreUsed() {
        val c = ElementSelector.candidates(listOf(node(tag = "section", attrs = mapOf("data-testid" to "ad-slot", "aria-label" to "Advertisement"))), 0)
        assertEquals("section[data-testid=\"ad-slot\"]", c[0])
        assertTrue(c.contains("section[aria-label=\"Advertisement\"]"))
    }

    @Test fun unsafeAttributeValuesAreDropped() {
        val c = ElementSelector.candidates(listOf(node(attrs = mapOf("aria-label" to "a\"]{}b", "data-testid" to "x,y"))), 0)
        assertTrue(c.none { it.contains("aria-label") || it.contains("data-testid") })
    }

    @Test fun anchorsUnderAStableAncestor() {
        val chain = listOf(node(tag = "p", nth = 2, same = 3), node(tag = "div"), node(id = "sidebar"), node(tag = "main"))
        val c = ElementSelector.candidates(chain, 0)
        assertTrue(c.contains("#sidebar > div > p:nth-of-type(2)"))
        assertTrue(c.contains("#sidebar div > p:nth-of-type(2)") || c.contains("#sidebar div"))
    }

    @Test fun lastResortIsTheFullPath() {
        val chain = listOf(node(tag = "span", nth = 1, same = 2), node(tag = "div", nth = 3, same = 4), node(tag = "section"))
        val c = ElementSelector.candidates(chain, 0)
        assertEquals("body > section > div:nth-of-type(3) > span:nth-of-type(1)", c.last())
    }

    @Test fun widerLevelsUseTheAncestor() {
        val chain = listOf(node(tag = "a", classes = listOf("link")), node(tag = "li", classes = listOf("item")), node(tag = "ul", classes = listOf("menu")))
        assertEquals("ul.menu", ElementSelector.candidates(chain, 2).first())
        assertEquals("li.item", ElementSelector.candidates(chain, 1).first())
        assertTrue(ElementSelector.candidates(chain, 3).isEmpty())
    }

    @Test fun candidatesAreSafeAndBounded() {
        val chain = (0 until 12).map { node(tag = "div", classes = listOf("c$it" + "x"), nth = 2, same = 3) }
        val c = ElementSelector.candidates(chain, 0)
        assertTrue(c.size <= ElementSelector.MAX_CANDIDATES)
        assertTrue(c.all { ElementSelector.isSafeSelector(it) })
    }

    @Test fun weirdClassNamesAreEscaped() {
        assertEquals("a\\:b", ElementSelector.escapeIdent("a:b"))
        assertEquals("\\31 23", ElementSelector.escapeIdent("123"))
        assertEquals("\\31 x", ElementSelector.escapeIdent("1x"))
        assertEquals("-\\31 x", ElementSelector.escapeIdent("-1x"))
        assertEquals("w\\.x", ElementSelector.escapeIdent("w.x"))
        assertNull(ElementSelector.escapeIdent("a\nb"))
        assertNull(ElementSelector.escapeIdent(""))
        assertEquals("\"a\\\"b\\\\\"", ElementSelector.quote("a\"b\\"))
    }

    @Test fun labels() {
        assertEquals("div#hero", ElementSelector.label(node(id = "hero")))
        assertEquals("p.lead", ElementSelector.label(node(tag = "p", classes = listOf("lead", "big"))))
        assertEquals("span", ElementSelector.label(node(tag = "span")))
    }

    @Test fun safeSelectorAcceptsWhatTheBuilderMakes() {
        listOf(
            "#a", ".b", "div.c.d", "a[href=\"x/y\"]", "body > div:nth-of-type(2) > p", "#x div > p:nth-of-type(12)", "section[aria-label=\"Close ad\"]",
            "[data-x=\"1\"]", "div.\\31 x", "#\\-", "div:nth-of-type(9999)", "a[title=\"a\\\"b\\\\\"]",
        ).forEach { assertTrue(it, ElementSelector.isSafeSelector(it)) }
    }

    @Test fun safeSelectorRejectsOtherFilterSyntax() {
        listOf(
            "", " ", "+js(set-constant, a, b)", "^script:has-text(x)", "div\n||evil.com^", "div##.x", "div#@#x", "div:has-text(ad)", "div:not(.x)",
            "div:matches-css(display: block)", "div{display:none}", "div;", "/* c */ div", "div[a=\"x\"", "div]", "div[[a]]", "a > ", "div\u0000",
            "div[a=\"x{y}\"]", "div'x'", "x".repeat(ElementSelector.MAX_SELECTOR + 1), "!comment", "div,p", "div:nth-of-type(2", "-div",
            // escapes can hide syntax: only the ones the builder emits (a leading digit, a lone dash) pass
            "div\\{background\\:red\\}", "div\\", ".a\\:b", "div[a=\"\\:style(x)\"]", "a[b=\"\\\"]", "a >", "a > > b", "a > b >", "div:nth-of-type(10000)", "a+b", "a~b",
        ).forEach { assertFalse(it, ElementSelector.isSafeSelector(it)) }
    }

    @Test fun theFullPathAlwaysSurvivesTheCandidateLimit() {
        // Every ancestor is a stable anchor and the node has many names: the limited slots fill up with non-unique candidates.
        val chain = (0 until 8).map { node(tag = "div", classes = listOf("a$it", "b$it", "c$it", "d$it").map { c -> c.replace(Regex("[0-9]"), "x") }, attrs = mapOf("data-component" to "box"), nth = 2, same = 3) }
        val c = ElementSelector.candidates(chain, 0)
        assertTrue(c.size <= ElementSelector.MAX_CANDIDATES)
        assertTrue(c.last().startsWith("body > div:nth-of-type(2) > "))
    }

    @Test fun aCutChainDoesNotGetABodyPrefix() {
        // 40 anonymous levels: the chain stops at MAX_CHAIN and does not reach <body>.
        val chain = (0 until ElementSelector.MAX_CHAIN).map { node(tag = "div", nth = 2, same = 3) }
        val cut = ElementSelector.candidates(chain, 0, rooted = false)
        assertTrue(cut.isNotEmpty())
        assertTrue(cut.none { it.startsWith("body") })
        assertTrue(cut.all { ElementSelector.isSafeSelector(it) })
        assertTrue(ElementSelector.candidates(chain, 0, rooted = true).last().startsWith("body > "))
    }

    @Test fun aFarAnchorIsUsedForADeepNode() {
        val chain = listOf(node(tag = "span", nth = 1, same = 2)) + (1..9).map { node(tag = "div") } + listOf(node(id = "content"), node(tag = "div"))
        val c = ElementSelector.candidates(chain, 0, rooted = false)
        assertTrue(c.any { it.startsWith("#content > ") && it.endsWith("span:nth-of-type(1)") })
    }

    @Test fun nonIdentifierTagIsIgnored() {
        assertTrue(ElementSelector.candidates(listOf(node(tag = "a b")), 0).isEmpty())
        assertNotNull(ElementSelector.candidates(listOf(node(tag = "my-widget")), 0).firstOrNull())
    }
}

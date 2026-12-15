package com.voluene.monobrowser.elementpicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ElementRulesTest {
    @Test fun ruleHostStripsWwwAndRejectsJunk() {
        assertEquals("example.com", ElementRules.ruleHost("www.Example.com"))
        assertEquals("m.example.com", ElementRules.ruleHost("m.example.com"))
        assertEquals("localhost", ElementRules.ruleHost("localhost"))
        assertEquals("192.168.0.1", ElementRules.ruleHost("192.168.0.1"))
        assertNull(ElementRules.ruleHost("[::1]"))
        assertNull(ElementRules.ruleHost(null))
        assertNull(ElementRules.ruleHost("a b.com"))
        assertNull(ElementRules.ruleHost(""))
    }

    @Test fun buildMakesAHostRule() {
        assertEquals("example.com##.banner", ElementRules.build("www.example.com", ".banner"))
        assertEquals("example.com##div > p:nth-of-type(2)", ElementRules.build("example.com", "div > p:nth-of-type(2)"))
    }

    @Test fun buildRefusesUnsafeInput() {
        assertNull(ElementRules.build("example.com", "+js(abort-on-property-read, x)"))
        assertNull(ElementRules.build("example.com", ".a\n||ads.com^"))
        assertNull(ElementRules.build("example.com", ""))
        assertNull(ElementRules.build("[::1]", ".a"))
        assertNull(ElementRules.build(null, ".a"))
    }

    @Test fun addAppendsOnceAndClosesTheLastLine() {
        assertEquals("a.com##.x\n", ElementRules.add("", "a.com##.x"))
        assertEquals("! mine\n||ads.com^\na.com##.x\n", ElementRules.add("! mine\n||ads.com^", "a.com##.x"))
        assertEquals("a.com##.x\n", ElementRules.add("a.com##.x\n", "a.com##.x"))
        assertEquals("a.com##.x\nb.com##.y\n", ElementRules.add("a.com##.x\n", "b.com##.y"))
    }

    @Test fun removeKeepsEverythingElse() {
        val text = "! mine\na.com##.x\n||ads.com^\n\nb.com##.y\n"
        assertEquals("! mine\n||ads.com^\n\nb.com##.y\n", ElementRules.remove(text, "a.com##.x"))
        assertEquals(text, ElementRules.remove(text, "c.com##.z"))
        assertEquals("", ElementRules.remove("a.com##.x\n", "a.com##.x"))
    }

    @Test fun forHostListsOnlyThatSite() {
        val text = """
            ! comments are ignored
            example.com##.banner
            www.example.com##div > p:nth-of-type(2)
            other.com##.banner
            sub.example.com##.sub
            example.com,other.com##.shared
            example.com##+js(abort-on-property-read, x)
            ##.generic
            example.com#@#.exception
            ||example.com^
            EXAMPLE.com##.banner
        """.trimIndent()
        val got = ElementRules.forHost(text, "www.example.com")
        assertEquals(
            listOf("example.com##.banner", "www.example.com##div > p:nth-of-type(2)", "EXAMPLE.com##.banner"),
            got.map { it.line },
        )
        assertEquals(listOf("sub.example.com##.sub"), ElementRules.forHost(text, "sub.example.com").map { it.line })
        assertEquals(emptyList<RemovedElement>(), ElementRules.forHost(text, null))
    }
}

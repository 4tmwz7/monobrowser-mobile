package com.voluene.monobrowser.elementpicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ElementRulesTest {
    @Test fun ruleHostIsTheExactHostAndRejectsJunk() {
        assertEquals("www.example.com", ElementRules.ruleHost("www.Example.com"))
        assertEquals("example.com", ElementRules.ruleHost("example.com."))
        assertEquals("m.example.com", ElementRules.ruleHost("m.example.com"))
        assertEquals("localhost", ElementRules.ruleHost("localhost"))
        assertEquals("192.168.0.1", ElementRules.ruleHost("192.168.0.1"))
        assertNull(ElementRules.ruleHost("[::1]"))
        assertNull(ElementRules.ruleHost(null))
        assertNull(ElementRules.ruleHost("a b.com"))
        assertNull(ElementRules.ruleHost("a#b.com"))
        assertNull(ElementRules.ruleHost("a,b.com"))
        assertNull(ElementRules.ruleHost(""))
    }

    @Test fun ruleHostNeverWidensToASuffix() {
        // `www.` used to be cut, which turned these into rules for a whole TLD / hosting suffix.
        assertEquals("www.pl", ElementRules.ruleHost("www.pl"))
        assertEquals("www.github.io", ElementRules.ruleHost("www.github.io"))
        assertEquals("www.com", ElementRules.ruleHost("www.com"))
        assertEquals("##.x".let { "www.pl$it" }, ElementRules.build("www.pl", ".x"))
        // A page that is itself a suffix or a single-label name has no rule host.
        assertNull(ElementRules.ruleHost("pl"))
        assertNull(ElementRules.ruleHost("com"))
        assertNull(ElementRules.ruleHost("github.io"))
        assertNull(ElementRules.ruleHost("co.uk"))
        assertNull(ElementRules.build("github.io", ".x"))
    }

    @Test fun buildMakesAHostRule() {
        assertEquals("www.example.com##.banner", ElementRules.build("www.example.com", ".banner"))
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
        assertEquals(
            listOf("example.com##.banner", "EXAMPLE.com##.banner"),
            ElementRules.forHost(text, "example.com").map { it.line },
        )
        assertEquals(listOf("www.example.com##div > p:nth-of-type(2)"), ElementRules.forHost(text, "www.example.com").map { it.line })
        assertEquals(listOf("sub.example.com##.sub"), ElementRules.forHost(text, "sub.example.com").map { it.line })
        assertEquals(emptyList<RemovedElement>(), ElementRules.forHost(text, null))
    }
}

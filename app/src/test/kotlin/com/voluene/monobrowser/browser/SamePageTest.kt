package com.voluene.monobrowser.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SamePageTest {
    private fun same(a: String, b: String) = assertTrue("$a ~ $b", SamePage.matches(a, b))
    private fun other(a: String, b: String) = assertFalse("$a !~ $b", SamePage.matches(a, b))

    @Test fun whatARedirectMayChange() {
        same("https://en.wikipedia.org/wiki/Cat", "https://en.m.wikipedia.org/wiki/Cat")
        same("http://example.com/a", "https://www.example.com/a")
        same("https://m.example.com/a?x=1", "https://example.com/a?x=1")
        same("https://Example.com:443/a/", "https://example.com/a#section")
        same("https://example.com", "https://example.com/")
        same("https://pl.wikipedia.org/wiki/Łódź", "https://pl.m.wikipedia.org/wiki/%c5%81%c3%b3d%c5%ba")
    }

    @Test fun anotherPageOfTheSameSiteIsAnotherPage() {
        other("https://example.com/article", "https://example.com/login")
        other("https://example.com/article", "https://example.com/404")
        other("https://example.com/article", "https://example.com/")
        other("https://example.com/a?id=1", "https://example.com/a?id=2")
        other("https://example.com/a", "https://example.com/a?next=%2Fa")
        other("https://example.com/A", "https://example.com/a")
    }

    @Test fun anotherSiteIsAnotherPage() {
        other("https://example.com/a", "https://example.org/a")
        other("https://example.com/a", "https://login.example.com/a")
        other("https://example.com/a", "https://example.com:8443/a")
        other("https://m.com/a", "https://com/a")
        other("file:///a", "file:///a")
    }
}

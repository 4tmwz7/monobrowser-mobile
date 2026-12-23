package com.voluene.monobrowser.userscripts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserscriptParserTest {
    private val sample = """
        // ==UserScript==
        // @name         Dark example
        // @namespace    https://example.org
        // @version      1.2
        // @description  Makes it dark
        // @match        https://*.example.com/*
        // @include      http://old.example.net/*
        // @exclude      https://example.com/login*
        // @exclude-match https://admin.example.com/*
        // @run-at       document-start
        // @grant        GM_addStyle
        // @grant        GM_xmlhttpRequest
        // @grant        GM_xmlhttpRequest
        // @grant        GM_registerMenuCommand
        // @connect      api.example.net
        // @require      https://cdn.example.net/lib.js
        // @noframes
        // ==/UserScript==
        GM_addStyle('body{background:#000}');
    """.trimIndent()

    @Test fun parsesTheMetadataBlock() {
        val m = UserscriptParser.parse(sample)!!
        assertEquals("Dark example", m.name)
        assertEquals("https://example.org", m.namespace)
        assertEquals("1.2", m.version)
        assertEquals(listOf("https://*.example.com/*"), m.matches)
        assertEquals(listOf("http://old.example.net/*"), m.includes)
        assertEquals(listOf("https://example.com/login*"), m.excludes)
        assertEquals(listOf("https://admin.example.com/*"), m.excludeMatches)
        assertEquals(RunAt.DOCUMENT_START, m.runAt)
        assertTrue(m.noFrames)
        assertEquals(listOf("GM_addStyle", "GM_xmlhttpRequest", "GM_registerMenuCommand"), m.grants)
        assertEquals(listOf("api.example.net"), m.connects)
        assertEquals(listOf("GM_registerMenuCommand", "@require"), m.unsupportedGrants)
    }

    @Test fun defaultsToDocumentIdle() {
        val m = UserscriptParser.parse("// ==UserScript==\n// @name x\n// @match *://*/*\n// ==/UserScript==\n")!!
        assertEquals(RunAt.DOCUMENT_IDLE, m.runAt)
        assertEquals(RunAt.DOCUMENT_END, UserscriptParser.parse("// ==UserScript==\n// @name x\n// @match *://*/*\n// @run-at document-end\n// ==/UserScript==")!!.runAt)
    }

    @Test fun rejectsWhatIsNotAUserscript() {
        assertNull(UserscriptParser.parse("console.log(1)"))
        assertNull(UserscriptParser.parse("// ==UserScript==\n// @match *://*/*\n// ==/UserScript=="))  // no name
        assertNull(UserscriptParser.parse("// ==UserScript==\n// @name x\n// ==/UserScript=="))  // no match / include
        assertNull(UserscriptParser.parse("// ==UserScript==\n// @name x\n// @match *://*/*\n"))  // no end
    }
}

class MatchPatternTest {
    private fun meta(matches: List<String> = emptyList(), includes: List<String> = emptyList(), excludes: List<String> = emptyList(), excludeMatches: List<String> = emptyList()) =
        UserscriptMeta("t", matches = matches, includes = includes, excludes = excludes, excludeMatches = excludeMatches)

    @Test fun subdomainWildcardMatchesTheDomainAndItsSubdomainsOnly() {
        val m = meta(listOf("https://*.example.com/*"))
        assertTrue(MatchPattern.applies(m, "https://example.com/"))
        assertTrue(MatchPattern.applies(m, "https://www.example.com/a?b=1"))
        assertTrue(MatchPattern.applies(m, "https://a.b.example.com:8443/x"))
        assertFalse(MatchPattern.applies(m, "https://notexample.com/"))
        assertFalse(MatchPattern.applies(m, "https://example.com.evil.net/"))
        assertFalse(MatchPattern.applies(m, "https://example.com@evil.net/"))
        assertFalse(MatchPattern.applies(m, "http://example.com/")) // scheme is exact
    }

    @Test fun starSchemeIsHttpAndHttps() {
        val m = meta(listOf("*://example.com/path/*"))
        assertTrue(MatchPattern.applies(m, "http://example.com/path/x"))
        assertTrue(MatchPattern.applies(m, "https://example.com/path/"))
        assertFalse(MatchPattern.applies(m, "https://example.com/other"))
        assertFalse(MatchPattern.applies(m, "ftp://example.com/path/x"))
    }

    @Test fun allUrlsAndFragments() {
        val m = meta(listOf("<all_urls>"))
        assertTrue(MatchPattern.applies(m, "https://anything.test/#frag"))
        assertFalse(MatchPattern.applies(m, "about:blank"))
        assertFalse(MatchPattern.applies(m, "data:text/html,hi"))
        // The fragment is not part of what a path pattern sees.
        assertFalse(MatchPattern.applies(meta(listOf("https://e.com/*#x")), "https://e.com/a#x"))
    }

    @Test fun wildcardHostsCannotBeSpoofedWithAQueryFragmentOrUserinfo() {
        val sub = meta(listOf("https://*.example.com/*"))
        assertFalse(MatchPattern.applies(sub, "https://evil.com?.example.com/"))
        assertFalse(MatchPattern.applies(sub, "https://evil.com?x=.example.com/"))
        assertFalse(MatchPattern.applies(sub, "https://evil.com#.example.com/"))
        assertFalse(MatchPattern.applies(sub, "https://evil.com@.example.com/"))
        assertFalse(MatchPattern.applies(sub, "https://user@evil.com\\.example.com/"))
        assertFalse(MatchPattern.applies(sub, "https://evil.com:.example.com/"))
        assertTrue(MatchPattern.applies(sub, "https://www.example.com:443/a?q=.example.com/"))
        val any = meta(listOf("https://*/admin"))
        assertTrue(MatchPattern.applies(any, "https://site.test/admin"))
        assertTrue(MatchPattern.applies(any, "https://site.test:8443/admin"))
        assertFalse(MatchPattern.applies(any, "https://evil.com?x=/admin"))
        assertFalse(MatchPattern.applies(any, "https://evil.com#/admin"))
        assertFalse(MatchPattern.applies(any, "https://evil.com@x/admin/"))
        assertFalse(MatchPattern.applies(any, "https://evil.com:abc/admin"))
        // Exact hosts: userinfo cannot put another host in front.
        val exact = meta(listOf("https://example.com/*"))
        assertFalse(MatchPattern.applies(exact, "https://example.com@evil.net/"))
        assertFalse(MatchPattern.applies(exact, "https://evil.net?example.com/"))
        // Explicit ports.
        val port = meta(listOf("http://localhost:8080/*"))
        assertTrue(MatchPattern.applies(port, "http://localhost:8080/x"))
        assertFalse(MatchPattern.applies(port, "http://localhost:9090/x"))
    }

    @Test fun patternsWithUrlDelimitersInTheHostAreInvalid() {
        assertNull(MatchPattern.matchRegex("https://*.example.com?/*"))
        assertNull(MatchPattern.matchRegex("https://user@example.com/*"))
        assertNull(MatchPattern.matchRegex("https://exa#mple.com/*"))
        assertNull(MatchPattern.matchRegex("https://exa\\mple.com/*"))
        assertNull(MatchPattern.matchRegex("https://*.example.com:80/*"))
        assertNull(MatchPattern.matchRegex("https://example.com:/*"))
        assertNull(MatchPattern.matchRegex("https://example.com:8x/*"))
    }

    @Test fun invalidMatchPatternsMatchNothing() {
        assertNull(MatchPattern.matchRegex("https://exa*mple.com/*"))
        assertNull(MatchPattern.matchRegex("chrome://x/*"))
        assertNull(MatchPattern.matchRegex("https://example.com"))
        assertFalse(MatchPattern.applies(meta(listOf("https://exa*mple.com/*")), "https://example.com/"))
    }

    @Test fun globsAndRegexIncludes() {
        assertTrue(MatchPattern.applies(meta(includes = listOf("*")), "https://x.y/"))
        assertTrue(MatchPattern.applies(meta(includes = listOf("https://news.*/article*")), "https://news.site/article/1"))
        assertTrue(MatchPattern.applies(meta(includes = listOf("/^https:\\/\\/(www\\.)?wiki\\.org\\//")), "https://www.wiki.org/x"))
        assertFalse(MatchPattern.applies(meta(includes = listOf("/^https:\\/\\/(www\\.)?wiki\\.org\\//")), "https://wiki.org.evil/x"))
        // A regex that does not compile is ignored, not a crash.
        assertFalse(MatchPattern.applies(meta(includes = listOf("/([/")), "https://x.y/"))
    }

    @Test fun excludesWin() {
        val m = meta(listOf("https://*.example.com/*"), excludes = listOf("https://example.com/login*"), excludeMatches = listOf("https://admin.example.com/*"))
        assertTrue(MatchPattern.applies(m, "https://example.com/home"))
        assertFalse(MatchPattern.applies(m, "https://example.com/login?next=1"))
        assertFalse(MatchPattern.applies(m, "https://admin.example.com/panel"))
    }

    @Test fun regexSourcesAreJavaScriptSafe() {
        // The same sources go into `new RegExp(...)` in the page: no Java-only constructs.
        val re = MatchPattern.matchRegex("https://*.example.com/a-b/*")!!
        assertFalse(re.contains("\\Q") || re.contains("(?<"))
        assertNotNull(Regex(re))
    }
}

class UserscriptInjectorTest {
    @Test fun wrapperKeepsTheSourceAndChecksTheUrl() {
        val source = "// ==UserScript==\n// @name A \"quoted\" name\n// @match https://example.com/*\n// @noframes\n// ==/UserScript==\nwindow.x = 1 // trailing comment"
        val script = Userscript("id-1", UserscriptParser.parse(source)!!)
        val js = UserscriptInjector.wrap(script, source)
        assertTrue(js.contains(source))
        assertTrue(js.contains("window.top!==window"))
        assertTrue(js.contains("\"A \\\"quoted\\\" name\""))
        // The source's trailing line comment cannot swallow the end of the wrapper.
        assertTrue(js.contains("// trailing comment\n};"))
        assertTrue(js.contains("__monoUS_"))
    }

    @Test fun originRulesNarrowConcreteMatchPatterns() {
        val exact = UserscriptMeta("t", matches = listOf("https://Example.com/watch*"))
        assertEquals(setOf("https://example.com"), UserscriptInjector.originRules(exact))

        val sub = UserscriptMeta("t", matches = listOf("*://*.example.com/*"))
        assertEquals(
            setOf("http://example.com", "http://*.example.com", "https://example.com", "https://*.example.com"),
            UserscriptInjector.originRules(sub),
        )

        val port = UserscriptMeta("t", matches = listOf("http://localhost:8080/*"))
        assertEquals(setOf("http://localhost:8080"), UserscriptInjector.originRules(port))
    }

    @Test fun originRulesFallBackToWildcardWhenUnsafeToNarrow() {
        assertEquals(setOf("*"), UserscriptInjector.originRules(UserscriptMeta("t", matches = listOf("<all_urls>"))))
        assertEquals(setOf("*"), UserscriptInjector.originRules(UserscriptMeta("t", matches = listOf("https://*/*"))))
        assertEquals(
            setOf("*"),
            UserscriptInjector.originRules(UserscriptMeta("t", matches = listOf("https://a.com/*"), includes = listOf("https://b.com/*"))),
        )
        assertEquals(emptySet<String>(), UserscriptInjector.originRules(UserscriptMeta("t", matches = listOf("file:///tmp/*"))))
    }
}

class UserscriptStoreTest {
    private fun script(name: String, body: String = "1") = "// ==UserScript==\n// @name $name\n// @match *://*/*\n// ==/UserScript==\n$body"

    @Test fun changesMadeBeforeTheStoredScriptsAreLoadedSurvive() {
        val dir = java.nio.file.Files.createTempDirectory("userscripts").toFile()
        try {
            val first = kotlinx.coroutines.test.TestScope()
            UserscriptStore(dir, first).apply { add(script("kept")); add(script("updated", "old")) }
            first.testScheduler.advanceUntilIdle()

            val second = kotlinx.coroutines.test.TestScope()
            val store = UserscriptStore(dir, second)
            store.add(script("updated", "new")) // the files have not been read yet
            second.testScheduler.advanceUntilIdle()
            assertEquals(setOf("kept", "updated"), store.scripts.value.map { it.meta.name }.toSet())

            val third = kotlinx.coroutines.test.TestScope()
            val reopened = UserscriptStore(dir, third)
            third.testScheduler.advanceUntilIdle()
            assertEquals(2, reopened.scripts.value.size)
            assertTrue(reopened.source(reopened.scripts.value.first { it.meta.name == "updated" }.id)!!.endsWith("new"))
            assertEquals(2, dir.listFiles { f -> f.name.endsWith(".user.js") }!!.size)
        } finally {
            dir.deleteRecursively()
        }
    }
}

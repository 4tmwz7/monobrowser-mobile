package com.voluene.monobrowser.search

import com.voluene.monobrowser.settings.SearchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSuggestionsTest {
    @Test fun urls() {
        val google = SearchSuggestions.url(SearchEngine.GOOGLE, " łódź pogoda ", "pl")!!
        assertTrue(google.startsWith("https://suggestqueries.google.com/complete/search?client=firefox"))
        assertTrue(google.endsWith("&hl=pl&q=%C5%82%C3%B3d%C5%BA%20pogoda"))
        assertEquals("https://duckduckgo.com/ac/?type=list&q=a%26b", SearchSuggestions.url(SearchEngine.DUCKDUCKGO, "a&b", "en"))
        assertNull(SearchSuggestions.url(SearchEngine.CUSTOM, "x", "en"))
        assertEquals("https://api.bing.com/osjson.aspx?query=x", SearchSuggestions.url(SearchEngine.BING, "x", "en"))
        assertEquals("https://ac.ecosia.org/autocomplete?type=list&q=x", SearchSuggestions.url(SearchEngine.ECOSIA, "x", "en"))
        assertNull(SearchSuggestions.url(SearchEngine.BRAVE, "x", "en"))
        assertNull(SearchSuggestions.url(SearchEngine.STARTPAGE, "x", "en"))
        assertNull(SearchSuggestions.url(SearchEngine.GOOGLE, "   ", "en"))
    }

    @Test fun parsesOpenSearchJson() {
        val body = """["łód",["łódź","Łódź","łódź pogoda","łód","",3,"łódka","łódź piotrkowska"],[],{"google:x":1}]"""
        assertEquals(listOf("łódź", "łódź pogoda", "łódka", "łódź piotrkowska"), SearchSuggestions.parse(body, "łód"))
        assertEquals(listOf("łódź"), SearchSuggestions.parse(body, "łód", limit = 1))
    }

    @Test fun garbageGivesNothing() {
        assertEquals(emptyList<String>(), SearchSuggestions.parse("<html>", "q"))
        assertEquals(emptyList<String>(), SearchSuggestions.parse("{}", "q"))
        assertEquals(emptyList<String>(), SearchSuggestions.parse("""["q"]""", "q"))
        assertEquals(emptyList<String>(), SearchSuggestions.parse("""["q", {"a":1}]""", "q"))
    }

    @Test fun cacheHitsCaseInsensitivelyAndExpires() {
        SearchSuggestions.clearCache()
        SearchSuggestions.putCache(SearchEngine.GOOGLE, " Kot ", "pl", listOf("kotek", "koty"), nowMs = 1_000L)
        assertEquals(listOf("kotek", "koty"), SearchSuggestions.cached(SearchEngine.GOOGLE, "kot", "pl", nowMs = 10_000L))
        assertNull(SearchSuggestions.cached(SearchEngine.DUCKDUCKGO, "kot", "pl", nowMs = 10_000L))
        assertNull(SearchSuggestions.cached(SearchEngine.GOOGLE, "kot", "pl", nowMs = 1_000L + 6 * 60_000L))
        SearchSuggestions.clearCache()
    }
}

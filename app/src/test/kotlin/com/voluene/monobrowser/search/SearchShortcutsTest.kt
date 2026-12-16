package com.voluene.monobrowser.search

import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.SettingsCodec
import com.voluene.monobrowser.ui.palette.PaletteEngine
import com.voluene.monobrowser.ui.palette.PaletteResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchShortcutsTest {
    private fun match(input: String, language: String = "pl") = SearchShortcuts.match(input, SearchShortcuts.DEFAULTS, language)

    @Test fun keywordAndQuery() {
        val m = match("w polska")!!
        assertEquals("polska", m.query)
        assertEquals("Wikipedia", m.shortcut.label)
        assertEquals("https://pl.wikipedia.org/w/index.php?search=polska", m.url)
        assertEquals("https://www.youtube.com/results?search_query=muzyka", match("yt muzyka")!!.url)
    }

    @Test fun bangFormCaseAndSpaces() {
        assertEquals("polska", match("!w polska")!!.query)
        assertEquals("polska", match("  W    polska  ")!!.query)
        assertEquals("rzeka wisła", match("w rzeka wisła")!!.query)
    }

    @Test fun nothingSpecialWithoutQueryOrKnownKeyword() {
        listOf("w", "!w", "w ", "!w   ", "wiki polska", "! w polska", "!!w polska", "polska w", "").forEach { assertNull(it, match(it)) }
    }

    @Test fun addressesAreNeverShortcuts() {
        listOf(
            "w.pl", "!w.pl", "w.pl polska", "w.pl/yt muzyka", "yt.com", "https://w.org x", "http://g search", "localhost:3000",
            "w:8080", "monobrowser://settings",
        ).forEach { assertNull(it, match(it)) }
        // A dot can never be part of a keyword, so no user shortcut can take over a domain.
        assertFalse(SearchShortcuts.isValidKeyword("w.pl"))
    }

    @Test fun theQueryIsEncodedAndCannotActAsAPlaceholder() {
        assertEquals("https://www.google.com/search?q=a%20%26%20b%3Dc%23d", match("g a & b=c#d")!!.url)
        assertEquals("https://www.google.com/search?q=%25s%20%7Blang%7D", match("g %s {lang}")!!.url)
        assertEquals("https://translate.google.com/?sl=auto&tl=pl&text=good%20day&op=translate", match("tr good day")!!.url)
        assertEquals("https://en.wikipedia.org/w/index.php?search=x", match("w x", "en")!!.url)
    }

    @Test fun languageCodes() {
        assertEquals("he", SearchShortcuts.languageCode("iw"))
        assertEquals("id", SearchShortcuts.languageCode("in"))
        assertEquals("pl", SearchShortcuts.languageCode("PL"))
        assertEquals("en", SearchShortcuts.languageCode(""))
    }

    @Test fun templates() {
        assertTrue(SearchShortcuts.isValidTemplate("https://example.com/?q=%s"))
        listOf("https://example.com/", "javascript:alert(%s)", "example.com/?q=%s", "https://exa mple.com/%s", "").forEach {
            assertFalse(it, SearchShortcuts.isValidTemplate(it))
        }
    }

    @Test fun editing() {
        val mine = SearchShortcut("!Me", " https://me.example/s?q=%s ", "")
        val added = SearchShortcuts.save(SearchShortcuts.DEFAULTS, null, mine)
        assertEquals("me", added.last().keyword)
        assertEquals("me.example", added.last().label)
        val renamed = SearchShortcuts.save(added, "w", SearchShortcut("wiki", SearchShortcuts.DEFAULTS[0].url, "Wikipedia"))
        assertEquals("wiki", renamed[0].keyword) // stays in its place
        assertEquals(added.size, renamed.size)
        assertTrue(SearchShortcuts.isTaken(added, "YT", "w"))
        assertFalse(SearchShortcuts.isTaken(added, "w", "w"))
        assertNull(SearchShortcuts.stored(SearchShortcuts.remove(added, "me")))
        assertNotNull(SearchShortcuts.stored(SearchShortcuts.remove(added, "w")))
    }

    @Test fun storedInSettings() {
        // Settings written before shortcuts existed use the built-in ones.
        assertNull(SettingsCodec.decode("{}")!!.searchShortcuts)
        assertEquals(SearchShortcuts.DEFAULTS, SearchShortcuts.effective(null))
        val list = listOf(
            SearchShortcut("X", "https://x.example/?q=%s"),
            SearchShortcut("x", "https://other.example/?q=%s"),
            SearchShortcut("bad", "ftp://x.example/%s"),
            SearchShortcut("a.b", "https://x.example/?q=%s"),
        )
        val read = SettingsCodec.decode(SettingsCodec.encode(AppSettings(searchShortcuts = list)))!!
        assertEquals(listOf(SearchShortcut("x", "https://x.example/?q=%s")), read.searchShortcuts)
        // All deleted stays deleted.
        assertEquals(emptyList<SearchShortcut>(), SettingsCodec.decode(SettingsCodec.encode(AppSettings(searchShortcuts = emptyList())))!!.searchShortcuts)
        // A broken entry never costs the rest of the settings.
        assertEquals(emptyList<SearchShortcut>(), SettingsCodec.decode("""{"searchShortcuts":[{"keyword":"z"}]}""")!!.searchShortcuts)
    }

    @Test fun theSuggestionComesFirstAndReplacesEngineSuggestions() {
        val results = PaletteEngine.addressBar("w polska", emptyList(), emptyList(), emptyList(), emptyList(), listOf("w polska pogoda"), match("w polska"))
        assertEquals("polska", (results[0] as PaletteResult.Shortcut).match.query)
        assertEquals(PaletteResult.Go("w polska", isSearch = true), results[1])
        assertEquals(2, results.size)
    }
}

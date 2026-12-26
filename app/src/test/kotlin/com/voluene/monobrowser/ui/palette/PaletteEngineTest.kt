package com.voluene.monobrowser.ui.palette

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteEngineTest {
    private val tabs = listOf(
        PaletteTab(1, "Wikipedia", "https://en.wikipedia.org/wiki/Main", false),
        PaletteTab(2, "Mail", "https://mail.example.com/", true),
    )
    private val bookmarks = listOf(
        PaletteLink("Wikipedia", "https://en.wikipedia.org/wiki/Main"), // same URL as an open tab
        PaletteLink("Rust blog", "https://blog.rust-lang.org/"),
        PaletteLink("Zażółć gęślą", "https://pl.example/zazolc"),
    )
    private val actions = listOf(
        PaletteAction(PaletteActionId.NEW_TAB, "New tab", "nowa karta"),
        PaletteAction(PaletteActionId.OPEN_SETTINGS, "Open settings", "ustawienia preferences"),
        PaletteAction(PaletteActionId.OPEN_HISTORY, "History", "historia"),
        PaletteAction(PaletteActionId.TOGGLE_ADBLOCK_SITE, "Disable adblock on this site", "reklamy ads"),
    )

    private fun search(q: String, history: List<PaletteLink> = emptyList()) =
        PaletteEngine.search(q, tabs, bookmarks, history, actions)

    @Test fun firstResultIsGoOrSearch() {
        val url = search("example.org").first() as PaletteResult.Go
        assertFalse(url.isSearch)
        val query = search("kotlin flow").first() as PaletteResult.Go
        assertTrue(query.isSearch)
        assertEquals("kotlin flow", query.input)
        assertTrue((search("https://a.com/x").first() as PaletteResult.Go).let { !it.isSearch })
    }

    @Test fun internalAddressesAreNeverSearches() {
        val exact = search("monobrowser://settings").first() as PaletteResult.Go
        assertFalse(exact.isSearch)
        assertEquals("monobrowser://settings", exact.input)
        // A prefix: Enter opens the first matching page, the others follow as further Go rows.
        val prefix = search("monobrowser://h").filterIsInstance<PaletteResult.Go>()
        assertEquals(listOf("monobrowser://history"), prefix.map { it.input })
        val all = search("monobrowser:").filterIsInstance<PaletteResult.Go>()
        assertEquals(com.voluene.monobrowser.browser.InternalPage.entries.map { it.address }, all.map { it.input })
        assertTrue(all.none { it.isSearch })
        // Unknown name: the typed text stays the Go row (the app answers with a message), still no search.
        val unknown = search("monobrowser://nope").first() as PaletteResult.Go
        assertFalse(unknown.isSearch)
        assertFalse(PaletteEngine.isSearchInput("monobrowser://nope"))
    }

    @Test fun emptyQueryHasNoGoRowAndListsTabsRecentPagesAndActions() {
        val r = search("")
        assertTrue(r.none { it is PaletteResult.Go })
        assertEquals(2, r.count { it is PaletteResult.OpenTab })
        assertTrue(r.any { it is PaletteResult.Run })
        // The caller passes the most recent pages for an empty query; at most MAX_RECENT are shown.
        val recent = (1..10).map { PaletteLink("Page $it", "https://p$it.com/") }
        val empty = PaletteEngine.search("", emptyList(), emptyList(), recent, emptyList())
        assertEquals(recent.take(PaletteEngine.MAX_RECENT), empty.filterIsInstance<PaletteResult.History>().map { it.link })
    }

    @Test fun emptyQueryListsOnlyTheFirstBookmarksIncludingFolders() {
        val all = (1..20).map { PaletteLink("Item $it", "https://x.example/$it", if (it % 2 == 0) "Folder" else "") }
        val r = PaletteEngine.search("", emptyList(), all, emptyList(), emptyList()).filterIsInstance<PaletteResult.Bookmark>()
        assertEquals(all.take(PaletteEngine.MAX_RECENT_BOOKMARKS), r.map { it.link })
    }

    @Test fun emptyQueryListsTheSamePageOnce() {
        val recent = listOf(
            PaletteLink("lakes - Search", "https://www.google.com/search?q=lakes&sxsrf=abc"),
            PaletteLink("lakes - Search", "https://google.com/search?q=lakes"), // the same search, other parameters
            PaletteLink("lakes - Search", "https://duck.example/?q=lakes"), // another site
            PaletteLink("", "https://google.com/a"),
            PaletteLink("", "https://google.com/b"), // no title: only the address counts
        )
        val empty = PaletteEngine.search("", emptyList(), emptyList(), recent, emptyList())
        assertEquals(listOf(recent[0], recent[2], recent[3]), empty.filterIsInstance<PaletteResult.History>().map { it.link })
        // Typed text still finds each address.
        val typed = PaletteEngine.search("lakes", emptyList(), emptyList(), recent.take(3), emptyList())
        assertEquals(recent.take(3), typed.filterIsInstance<PaletteResult.History>().map { it.link })
    }

    @Test fun groupsAreOrderedGoTabsBookmarksHistoryActions() {
        val r = search("e", history = listOf(PaletteLink("Hist e", "https://hist.example/")))
        val sections = r.map { it.section() }
        assertEquals(sections.sortedBy { it.ordinal }, sections)
        assertTrue(sections.containsAll(listOf(PaletteSection.GO, PaletteSection.TABS, PaletteSection.HISTORY, PaletteSection.ACTIONS)))
    }

    @Test fun bookmarkAlreadyOpenAsTabIsNotRepeated() {
        val r = search("wiki")
        assertEquals(1, r.count { it is PaletteResult.OpenTab })
        assertEquals(0, r.count { it is PaletteResult.Bookmark })
    }

    @Test fun historyDuplicatesOfTabsAndBookmarksAreDropped() {
        val h = listOf(PaletteLink("Rust", "https://blog.rust-lang.org/"), PaletteLink("Other rust", "https://other.example/rust"))
        val r = search("rust", h)
        assertEquals(1, r.count { it is PaletteResult.Bookmark })
        assertEquals(listOf("https://other.example/rust"), r.filterIsInstance<PaletteResult.History>().map { it.link.url })
    }

    @Test fun matchingIgnoresCaseAndDiacritics() {
        assertEquals(1, search("ZAZOLC").count { it is PaletteResult.Bookmark })
        assertEquals(1, search("gesla").count { it is PaletteResult.Bookmark })
    }

    @Test fun allWordsMustMatchAndKeywordsCount() {
        assertEquals(listOf(PaletteActionId.OPEN_SETTINGS), search("preferences").filterIsInstance<PaletteResult.Run>().map { it.action.id })
        assertEquals(listOf(PaletteActionId.TOGGLE_ADBLOCK_SITE), search("adblock site").filterIsInstance<PaletteResult.Run>().map { it.action.id })
        assertEquals(0, search("adblock history").count { it is PaletteResult.Run })
    }

    @Test fun fuzzyFallbackForActionsOnly() {
        val r = search("ostg") // subsequence of "open settings"
        assertEquals(listOf(PaletteActionId.OPEN_SETTINGS), r.filterIsInstance<PaletteResult.Run>().map { it.action.id })
    }

    @Test fun titlePrefixRanksBeforeUrlOnlyMatch() {
        val links = listOf(PaletteLink("About rust", "https://a.example/"), PaletteLink("Rust blog", "https://b.example/"))
        val r = PaletteEngine.search("rust", emptyList(), links, emptyList(), emptyList()).filterIsInstance<PaletteResult.Bookmark>()
        assertEquals("Rust blog", r.first().link.title)
    }

    @Test fun limitsPerGroup() {
        val many = (1..20).map { PaletteLink("Item $it", "https://x.example/$it") }
        val r = PaletteEngine.search("item", emptyList(), many, many, emptyList())
        assertEquals(PaletteEngine.MAX_BOOKMARKS, r.count { it is PaletteResult.Bookmark })
        assertEquals(PaletteEngine.MAX_HISTORY, r.count { it is PaletteResult.History })
        // History never repeats a URL that is already shown as a bookmark.
        val shown = r.filterIsInstance<PaletteResult.Bookmark>().map { it.link.url }.toSet()
        assertTrue(r.filterIsInstance<PaletteResult.History>().none { it.link.url in shown })
    }

    @Test fun tabsOfOtherWorkspacesAreSearchableByWorkspaceName() {
        val all = listOf(
            PaletteTab(1, "Docs", "https://docs.example/", false, workspace = "Main"),
            PaletteTab(2, "Tracker", "https://tracker.example/", false, workspace = "Praca"),
        )
        val byName = PaletteEngine.search("praca", all, emptyList(), emptyList(), emptyList())
            .filterIsInstance<PaletteResult.OpenTab>()
        assertEquals(listOf(2L), byName.map { it.tab.id })
        assertEquals("Praca", byName.single().tab.workspace)
        // Title search still works across workspaces.
        assertEquals(listOf(1L), PaletteEngine.search("docs", all, emptyList(), emptyList(), emptyList()).filterIsInstance<PaletteResult.OpenTab>().map { it.tab.id })
    }

    @Test fun workspaceActionsKeepTheirArgument() {
        val switch = PaletteAction(PaletteActionId.SWITCH_WORKSPACE, "Switch to workspace Praca", "przestrzen przelacz workspace", arg = "ws-praca")
        val hit = PaletteEngine.search("przelacz", emptyList(), emptyList(), emptyList(), listOf(switch) + actions)
            .filterIsInstance<PaletteResult.Run>().single()
        assertEquals("ws-praca", hit.action.arg)
        assertEquals(PaletteActionId.SWITCH_WORKSPACE, hit.action.id)
    }

    @Test fun foldMapsLettersWithoutDecomposition() {
        assertEquals("lodz zolc", PaletteEngine.fold("Łódź Żółć"))
        assertEquals("strasse", PaletteEngine.fold("Straße"))
    }

    @Test fun suggestionsFollowTheSearchRowOnlyForSearches() {
        val r = PaletteEngine.search("lodz", emptyList(), emptyList(), emptyList(), emptyList(), listOf("lodz pogoda", "LODZ", "lodz kaliska", "a", "b", "c"))
        assertEquals(PaletteResult.Go("lodz", true), r[0])
        assertEquals(
            listOf("lodz pogoda", "lodz kaliska", "a", "b"),
            r.filterIsInstance<PaletteResult.Suggestion>().map { it.text },
        )
        assertEquals(PaletteSection.GO, r[1].section())
        // A URL is opened, not searched: no suggestions.
        val url = PaletteEngine.search("example.com", emptyList(), emptyList(), emptyList(), emptyList(), listOf("example.com login"))
        assertTrue(url.none { it is PaletteResult.Suggestion })
    }

    @Test fun hostFirstMatchesShortUrlLabel() {
        for (url in listOf("https://www.Example.com/a/", "http://example.com", "https://sub.example.com/x?y=1", "example.com/", "ftp://www.a.b/")) {
            assertEquals(com.voluene.monobrowser.util.UrlUtils.shortUrlLabel(url), PaletteEngine.hostFirst(url))
        }
    }

    // --- Address bar: URL box by default, commands after a slash ---

    private fun bar(q: String, history: List<PaletteLink> = emptyList()) =
        PaletteEngine.addressBar(q, tabs, bookmarks, history, actions)

    @Test fun addressBarIsAPlainUrlBoxWithoutTheSlash() {
        val r = bar("e", history = listOf(PaletteLink("Hist e", "https://hist.example/")))
        assertTrue(r.first() is PaletteResult.Go)
        assertTrue(r.none { it is PaletteResult.Run || it is PaletteResult.OpenTab })
        assertTrue(r.any { it is PaletteResult.History })
        assertTrue(bar("").none { it is PaletteResult.Run || it is PaletteResult.OpenTab })
    }

    @Test fun slashListsAllCommands() {
        val r = bar("/")
        assertEquals(actions.map { it.id }, r.filterIsInstance<PaletteResult.Run>().map { it.action.id })
        assertTrue(r.none { it is PaletteResult.Go })
    }

    @Test fun slashCommandsByLabelOrAliasWithoutSpaces() {
        fun first(q: String) = (bar(q).first() as PaletteResult.Run).action.id
        assertEquals(PaletteActionId.NEW_TAB, first("/newtab"))
        assertEquals(PaletteActionId.NEW_TAB, first("/nowakarta"))
        assertEquals(PaletteActionId.NEW_TAB, first("/new"))
        assertEquals(PaletteActionId.OPEN_SETTINGS, first("/ustawienia"))
        assertEquals(PaletteActionId.OPEN_HISTORY, first("/HISTORIA"))
        assertEquals(PaletteActionId.OPEN_SETTINGS, first("  /opensett"))
    }

    @Test fun slashAlsoFindsOpenTabsAfterCommands() {
        val r = bar("/wiki")
        assertEquals(listOf(1L), r.filterIsInstance<PaletteResult.OpenTab>().map { it.tab.id })
    }

    @Test fun slugs() {
        assertEquals("nowakarta", PaletteEngine.slug("Nowa karta"))
        assertEquals("zamknijkarte", PaletteEngine.slug("Zamknij kartę"))
        assertEquals("trybpulpitu", PaletteEngine.slug("Tryb pulpitu!"))
    }
    @Test fun pageThemeActionFoundByEitherLanguage() {
        for (q in listOf("page theme", "motyw", "ciemny", "dark")) {
            val themeAction = PaletteAction(PaletteActionId.PAGE_THEME_SITE, "Page theme for this site", "motyw strony ciemny jasny dark light")
            val ids = PaletteEngine.search(q, tabs, bookmarks, emptyList(), actions + themeAction).filterIsInstance<PaletteResult.Run>().map { it.action.id }
            assertTrue(q, PaletteActionId.PAGE_THEME_SITE in ids)
        }
    }

    @Test fun theCaseOfTheHostDoesNotMakeAnotherPage() {
        val recent = listOf(PaletteLink("A", "https://Example.COM/a"), PaletteLink("A", "https://www.example.com/a?utm=1"))
        val rows = PaletteEngine.search("", emptyList(), emptyList(), recent, emptyList()).filterIsInstance<PaletteResult.History>()
        assertEquals(listOf(recent[0]), rows.map { it.link })
    }
}

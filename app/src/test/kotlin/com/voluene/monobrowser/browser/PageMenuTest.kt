package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageMenuTest {
    private fun hit(p: Boolean = false, e: Boolean = false, l: String = "", i: String = "", s: String = "") = PageMenuHit(p, e, l, i, s)

    @Test fun parsesTheReport() {
        val h = PageMenuLogic.parse("""{"p":false,"e":true,"l":" https://a.com ","i":"","s":"abc","extra":1}""")!!
        assertTrue(h.editable)
        assertFalse(h.prevented)
        assertEquals("https://a.com", h.link)
        assertEquals("abc", h.selection)
    }

    @Test fun rejectsWhatIsNotAReport() {
        assertNull(PageMenuLogic.parse(null))
        assertNull(PageMenuLogic.parse("not json"))
        assertNull(PageMenuLogic.parse("[1,2]"))
        assertNull(PageMenuLogic.parse("x".repeat(20_000)))
        // A hostile page posting nonsense types: still a plain report or nothing, never a crash.
        assertNull(PageMenuLogic.parse("""{"p":"yes","e":[1]}"""))
    }

    @Test fun overlongFieldsAreCut() {
        val h = PageMenuLogic.parse("""{"s":"${"a".repeat(5000)}"}""")
        // 5000 chars is under the message cap: the selection is cut to what the menu uses.
        assertEquals(PageMenuLogic.MAX_SELECTION, h!!.selection.length)
    }

    @Test fun aPageThatHandledTheClickIsLeftAlone() {
        assertEquals(PageMenuDecision.Ignore, PageMenuLogic.decide(hit(p = true, s = "text")))
        assertEquals(PageMenuDecision.Ignore, PageMenuLogic.decide(hit(p = true, l = "https://a.com")))
    }

    @Test fun editableFieldsKeepTheWebViewsBehaviour() {
        assertEquals(PageMenuDecision.Ignore, PageMenuLogic.decide(hit(e = true, s = "text")))
    }

    @Test fun linksAndPicturesGoToTheLinkMenu() {
        assertEquals(PageMenuDecision.LinkOrImage("https://a.com", null), PageMenuLogic.decide(hit(l = "https://a.com", s = "sel")))
        assertEquals(PageMenuDecision.LinkOrImage("", "https://a.com/i.png"), PageMenuLogic.decide(hit(i = "https://a.com/i.png")))
        assertEquals(PageMenuDecision.LinkOrImage("https://a.com", "data:image/png;base64,AAAA"), PageMenuLogic.decide(hit(l = "https://a.com", i = "data:image/png;base64,AAAA")))
    }

    @Test fun anUnusablePictureIsJustPage() {
        assertEquals(PageMenuDecision.Page, PageMenuLogic.decide(hit(i = "file:///x.png")))
    }

    @Test fun selectionThenPage() {
        assertEquals(PageMenuDecision.Selection("hello world"), PageMenuLogic.decide(hit(s = "  hello world ")))
        assertEquals(PageMenuDecision.Page, PageMenuLogic.decide(hit(s = "   ")))
        assertEquals(PageMenuDecision.Page, PageMenuLogic.decide(hit()))
    }

    @Test fun onlyAFreshMousePressCounts() {
        assertTrue(PageMenuLogic.isRecentPress(1000, 1200))
        assertFalse(PageMenuLogic.isRecentPress(1000, 1000 + PageMenuLogic.PRESS_WINDOW_MS + 1))
        assertFalse(PageMenuLogic.isRecentPress(0, 100)) // never pressed: a touch long press
        assertFalse(PageMenuLogic.isRecentPress(1000, 900)) // clock went backwards
    }

    @Test fun pageMenuEntries() {
        assertEquals(
            listOf(
                PageMenuAction.BACK, PageMenuAction.FORWARD, PageMenuAction.RELOAD, PageMenuAction.PRINT, PageMenuAction.TRANSLATE,
                PageMenuAction.READ_ALOUD, PageMenuAction.ADD_TO_NOTE, PageMenuAction.COPY_PAGE_LINK, PageMenuAction.PAGE_INFO, PageMenuAction.SELECT_ALL,
            ),
            PageMenuLogic.pageActions(isWeb = true, isPrivate = false),
        )
    }

    @Test fun privateTabsNeverOfferNotes() {
        assertFalse(PageMenuAction.ADD_TO_NOTE in PageMenuLogic.pageActions(isWeb = true, isPrivate = true))
        assertFalse(PageMenuAction.ADD_SELECTION_TO_NOTE in PageMenuLogic.selectionActions("text", isWeb = true, isPrivate = true))
        // Highlights of a private tab stay in memory, so they are still offered.
        assertTrue(PageMenuAction.HIGHLIGHT_SELECTION in PageMenuLogic.selectionActions("text", isWeb = true, isPrivate = true))
        assertFalse(PageMenuAction.HIGHLIGHT_SELECTION in PageMenuLogic.selectionActions("text", isWeb = false, isPrivate = false))
    }

    @Test fun nonWebPagesGetTheBasicsOnly() {
        assertEquals(
            listOf(PageMenuAction.BACK, PageMenuAction.FORWARD, PageMenuAction.RELOAD, PageMenuAction.SELECT_ALL),
            PageMenuLogic.pageActions(isWeb = false, isPrivate = false),
        )
    }

    @Test fun selectionEntriesOfferLinkOnlyForAddresses() {
        val plain = PageMenuLogic.selectionActions("two words", true, false)
        assertEquals(
            listOf(
                PageMenuAction.COPY_SELECTION, PageMenuAction.SEARCH_SELECTION, PageMenuAction.READ_SELECTION,
                PageMenuAction.HIGHLIGHT_SELECTION, PageMenuAction.ADD_SELECTION_TO_NOTE,
            ),
            plain,
        )
        val url = PageMenuLogic.selectionActions("https://example.com/x", true, false)
        assertEquals(PageMenuAction.OPEN_SELECTION_LINK, url[2])
        assertEquals(true, PageMenuAction.OPEN_SELECTION_LINK in PageMenuLogic.selectionActions("example.com", true, false))
    }

    @Test fun selectionIsShownOnOneShortLine() {
        assertEquals("a b c", PageMenuLogic.shortSelection("  a\n b\t c "))
        assertEquals(28, PageMenuLogic.shortSelection("x".repeat(100)).length)
        assertTrue(PageMenuLogic.shortSelection("x".repeat(100)).endsWith("…"))
        assertEquals("one two", PageMenuLogic.searchQuery(" one\n\ntwo "))
        assertEquals(500, PageMenuLogic.searchQuery("y".repeat(900)).length)
    }

    @Test fun paragraphsForReadingAloud() {
        assertEquals(listOf("one", "two", "three"), PageMenuLogic.paragraphs("one\n\ntwo\n three \n"))
        assertEquals(emptyList<String>(), PageMenuLogic.paragraphs("  \n "))
    }

    @Test fun theScriptReportsThroughTheBridgeOnly() {
        val script = PageMenuScript.SCRIPT
        assertTrue(script.contains("window.${PageMenuScript.BRIDGE}"))
        assertTrue(script.contains("addEventListener('contextmenu'"))
        // Capture phase (a page's stopPropagation cannot hide the event), top frame, the user's own clicks.
        assertTrue(script.contains("},true)"))
        assertTrue(script.contains("window.top!==window"))
        assertTrue(script.contains("e.isTrusted"))
        assertTrue(script.contains("setTimeout"))
        assertTrue(script.contains("defaultPrevented"))
        assertFalse(script.contains("\n"))
    }

    @Test fun aReportCountsOnlyFromTheOriginOfTheShownPage() {
        assertTrue(PageMenuLogic.fromPageOrigin("https://example.com", "https://example.com/a/b?q=1"))
        assertTrue(PageMenuLogic.fromPageOrigin("https://EXAMPLE.com:443", "https://example.com/"))
        assertTrue(PageMenuLogic.fromPageOrigin("http://example.com:8080", "http://example.com:8080/x"))
        // Another origin (an ad frame, a stale report from the page left), another scheme or port.
        assertFalse(PageMenuLogic.fromPageOrigin("https://ads.example.net", "https://example.com/"))
        assertFalse(PageMenuLogic.fromPageOrigin("http://example.com", "https://example.com/"))
        assertFalse(PageMenuLogic.fromPageOrigin("https://example.com:8443", "https://example.com/"))
        assertFalse(PageMenuLogic.fromPageOrigin("https://sub.example.com", "https://example.com/"))
        // Nothing to compare with: data / error pages, opaque origins, no page.
        assertFalse(PageMenuLogic.fromPageOrigin("null", "https://example.com/"))
        assertFalse(PageMenuLogic.fromPageOrigin("https://example.com", null))
        assertFalse(PageMenuLogic.fromPageOrigin("https://example.com", "about:blank"))
        assertFalse(PageMenuLogic.fromPageOrigin(null, "https://example.com/"))
    }
}

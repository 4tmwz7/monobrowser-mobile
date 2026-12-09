package com.voluene.monobrowser.highlights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HighlightUrlTest {
    @Test fun keyIgnoresSchemeFragmentTrackersWwwCaseOfHostAndTrailingSlash() {
        val base = HighlightUrl.key("https://Example.com/a/b?x=1")
        assertEquals("example.com/a/b?x=1", base)
        assertEquals(base, HighlightUrl.key("http://example.com/a/b/?x=1#section"))
        assertEquals(base, HighlightUrl.key("https://example.com/a/b?utm_source=n&x=1&fbclid=abc#top"))
        assertEquals(base, HighlightUrl.key("https://user:pw@example.com:443/a/b?x=1"))
    }

    @Test fun keyKeepsWhatMakesAPageDifferent() {
        assertEquals("example.com/", HighlightUrl.key("https://example.com"))
        assertEquals("example.com/", HighlightUrl.key("https://example.com/?"))
        assertEquals("example.com:8080/a", HighlightUrl.key("https://example.com:8080/a"))
        assertEquals("www.example.com/a", HighlightUrl.key("https://www.example.com/a"))
        assertEquals("example.com/A?id=2", HighlightUrl.key("https://example.com/A?id=2"))
        assertFalse(HighlightUrl.key("https://example.com/a?id=1") == HighlightUrl.key("https://example.com/a?id=2"))
        assertEquals("youtube.com/watch?v=abc", HighlightUrl.key("https://www.youtube.com/watch?v=abc&si=track".replace("www.", "")))
    }

    @Test fun onlyHttpPagesHaveKeys() {
        assertNull(HighlightUrl.key("about:blank"))
        assertNull(HighlightUrl.key("monobrowser://notes"))
        assertNull(HighlightUrl.key("file:///sdcard/a.html"))
        assertNull(HighlightUrl.key("data:text/html,x"))
        assertNull(HighlightUrl.key("https://"))
        assertNull(HighlightUrl.key("https://" + "a".repeat(3000) + ".com/"))
    }

    @Test fun cleanDropsFragmentAndTrackersOnly() {
        assertEquals("https://example.com/a?x=1", HighlightUrl.clean(" https://example.com/a?x=1&utm_medium=m#frag "))
    }
}

class HighlightOpsTest {
    private val url = "https://example.com/a"
    private val key = HighlightUrl.key(url)!!
    private fun h(id: String, quote: String = "quote $id", prefix: String = "", suffix: String = "") = Highlight(id, quote, prefix, suffix, "", 1)
    private fun add(d: HighlightData, h: Highlight, now: Long = 10) = HighlightOps.add(d, key, url, "Title", h, now)

    @Test fun addsAndFindsByKey() {
        val (data, result) = add(HighlightData(), h("h1"))
        assertEquals(HighlightOps.AddResult.ADDED, result)
        val page = HighlightOps.page(data, key)!!
        assertEquals(listOf("h1"), page.highlights.map { it.id })
        assertEquals("Title", page.title)
        assertEquals(10L, page.updatedAt)
    }

    @Test fun sameSpotOrSameIdIsADuplicate() {
        val (one, _) = add(HighlightData(), h("h1", "same", "p", "s"))
        assertEquals(HighlightOps.AddResult.DUPLICATE, add(one, h("h2", "same", "p", "s")).second)
        assertEquals(HighlightOps.AddResult.DUPLICATE, add(one, h("h1", "other")).second)
        // the same words in another place on the page (other context) are another highlight
        assertEquals(HighlightOps.AddResult.ADDED, add(one, h("h2", "same", "x", "y")).second)
    }

    @Test fun aPageHoldsAtMostMaxPerPage() {
        var data = HighlightData()
        repeat(HighlightOps.MAX_PER_PAGE) { data = add(data, h("h$it")).first }
        assertEquals(HighlightOps.AddResult.FULL, add(data, h("extra")).second)
        assertEquals(HighlightOps.MAX_PER_PAGE, HighlightOps.page(data, key)!!.highlights.size)
    }

    @Test fun theLeastRecentPageGoesWhenThereAreTooManyPages() {
        var data = HighlightData()
        for (i in 0 until HighlightOps.MAX_PAGES) data = HighlightOps.add(data, "e.com/$i", "https://e.com/$i", "", h("h$i"), now = i + 1L).first
        data = HighlightOps.add(data, "e.com/new", "https://e.com/new", "", h("hn"), now = 5000).first
        assertEquals(HighlightOps.MAX_PAGES, data.pages.size)
        assertNull(HighlightOps.page(data, "e.com/0"))
        assertNotNull(HighlightOps.page(data, "e.com/new"))
    }

    @Test fun removingTheLastHighlightDropsThePage() {
        var data = add(HighlightData(), h("h1")).first
        data = add(data, h("h2")).first
        data = HighlightOps.remove(data, key, "h1")
        assertEquals(listOf("h2"), HighlightOps.page(data, key)!!.highlights.map { it.id })
        data = HighlightOps.remove(data, key, "h2")
        assertTrue(data.pages.isEmpty())
        assertEquals(data, HighlightOps.remove(data, key, "nope"))
    }

    @Test fun notesAreTrimmedAndLimited() {
        var data = add(HighlightData(), h("h1")).first
        data = HighlightOps.setNote(data, key, "h1", "  thought \n", 20)
        assertEquals("thought", HighlightOps.page(data, key)!!.highlights[0].note)
        assertEquals(20L, HighlightOps.page(data, key)!!.updatedAt)
        data = HighlightOps.setNote(data, key, "h1", "x".repeat(HighlightOps.MAX_NOTE + 50), 21)
        assertEquals(HighlightOps.MAX_NOTE, HighlightOps.page(data, key)!!.highlights[0].note.length)
        data = HighlightOps.setNote(data, key, "h1", "", 22)
        assertEquals("", HighlightOps.page(data, key)!!.highlights[0].note)
    }

    @Test fun noteIdIsRemembered() {
        val data = HighlightOps.setNoteId(add(HighlightData(), h("h1")).first, key, "n-1")
        assertEquals("n-1", HighlightOps.page(data, key)!!.noteId)
    }

    @Test fun mergeAddsWhatWeDoNotHaveAndKeepsOurs() {
        val ours = add(HighlightData(), h("a", "alpha")).first.let { HighlightOps.setNoteId(it, key, "n-ours") }
        val theirsPage = PageHighlights(key, url, "Other", "n-theirs", listOf(h("a", "alpha"), h("b", "beta"), h("c", "alpha")), 99)
        val other = PageHighlights("other.com/", "https://other.com/", "O", "", listOf(h("z", "zeta")), 5)
        val merged = HighlightOps.merge(ours, HighlightData(pages = listOf(theirsPage, other)), replace = false)
        val page = HighlightOps.page(merged, key)!!
        // "c" is the same spot as our "a" (other id, same quote and context): not added twice
        assertEquals(listOf("a", "b"), page.highlights.map { it.id }.sorted())
        assertEquals("n-ours", page.noteId)
        assertEquals("Title", page.title)
        assertEquals(99L, page.updatedAt)
        assertNotNull(HighlightOps.page(merged, "other.com/"))
    }

    @Test fun replaceTakesTheirsSanitized() {
        val ours = add(HighlightData(), h("a")).first
        val bad = PageHighlights("wrong-key", "https://example.com/zzz", "", "", listOf(h("a")), 1)
        val good = PageHighlights("other.com/", "https://other.com/", "O", "", listOf(h("z"), h("bad id!"), h("e", "  ")), 5)
        val merged = HighlightOps.merge(ours, HighlightData(pages = listOf(bad, good)), replace = true)
        assertEquals(listOf("other.com/"), merged.pages.map { it.key })
        assertEquals(listOf("z"), merged.pages[0].highlights.map { it.id })
    }

    @Test fun sanitizeEnforcesShapeAndLimits() {
        val long = "w ".repeat(HighlightOps.MAX_QUOTE)
        val page = PageHighlights(
            key, "$url#frag", "  A \n title ", "../evil",
            listOf(
                Highlight("ok", " spaced   quote ", "p".repeat(500), "s".repeat(500), "  n  "),
                Highlight("ok", "duplicate id"),
                Highlight("long", long),
                Highlight("", "no id"),
            ),
        )
        val clean = HighlightOps.sanitize(HighlightData(pages = listOf(page, page)))
        assertEquals(1, clean.pages.size)
        val p = clean.pages[0]
        assertEquals(url, p.url)
        assertEquals("A title", p.title)
        assertEquals("", p.noteId)
        assertEquals(listOf("ok"), p.highlights.map { it.id })
        assertEquals("spaced quote", p.highlights[0].quote)
        assertEquals(HighlightOps.MAX_CONTEXT, p.highlights[0].prefix.length)
        assertEquals("n", p.highlights[0].note)
    }

    @Test fun idsAreSafeForTheScript() {
        assertTrue(HighlightIds.isValid(HighlightIds.newId()))
        assertFalse(HighlightIds.isValid("a\"b"))
        assertFalse(HighlightIds.isValid(""))
        assertFalse(HighlightIds.isValid("x".repeat(41)))
    }
}

class HighlightCodecTest {
    @Test fun roundTrip() {
        val page = PageHighlights("example.com/a", "https://example.com/a", "T", "n-1", listOf(Highlight("h1", "q \"x\" żółw", "p", "s", "note\nline", 7)), 9)
        val text = HighlightCodec.encode(HighlightData(pages = listOf(page)))
        assertEquals(HighlightData(pages = listOf(page)), HighlightCodec.decode(text))
    }

    @Test fun unreadableFilesDecodeToNullAndUnknownKeysAreIgnored() {
        assertNull(HighlightCodec.decode("not json"))
        assertNull(HighlightCodec.decode("[]"))
        assertEquals(HighlightData(), HighlightCodec.decode("{\"future\":1,\"pages\":[]}"))
        assertEquals(HighlightData(), HighlightCodec.decode("{\"version\":9}"))
    }

    @Test fun invalidEntriesAreDroppedOnRead() {
        val text = "{\"pages\":[{\"key\":\"nope\",\"url\":\"https://example.com/a\",\"highlights\":[{\"id\":\"h1\",\"quote\":\"q\"}]}]}"
        assertEquals(HighlightData(), HighlightCodec.decode(text))
    }
}

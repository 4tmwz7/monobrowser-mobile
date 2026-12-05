package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DropIntakeTest {
    @Test fun acceptsTheTextTypesOnly() {
        assertTrue(DropIntake.accepts(setOf("text/plain")))
        assertTrue(DropIntake.accepts(listOf("image/png", "text/uri-list")))
        assertTrue(DropIntake.accepts(setOf("text/html; charset=utf-8")))
        assertFalse(DropIntake.accepts(setOf("image/png", "application/pdf")))
        assertFalse(DropIntake.accepts(emptySet<String>()))
    }

    @Test fun uriListSkipsCommentsAndNonWebAddresses() {
        assertEquals("https://a.com/x", DropIntake.firstUri("# a comment\r\nfile:///etc/passwd\r\nhttps://a.com/x\r\nhttps://b.com"))
        assertNull(DropIntake.firstUri("javascript:alert(1)"))
        assertNull(DropIntake.firstUri(""))
    }

    @Test fun firstLinkOfHtml() {
        assertEquals("https://a.com/p?x=1&y=2", DropIntake.firstHref("""<p><a class="l" href="https://a.com/p?x=1&amp;y=2">hi</a> <a href='https://b.com'>b</a></p>"""))
        assertEquals("https://b.com", DropIntake.firstHref("""<a href="javascript:x()">x</a><a href=https://b.com>b</a>"""))
        assertNull(DropIntake.firstHref("<b>no link</b>"))
    }

    @Test fun theLinkWinsOverTheTextOverTheHtml() {
        assertEquals("https://u.com", DropIntake.extract(listOf("https://u.com"), listOf("text"), listOf("""<a href="https://h.com">h</a>""")))
        assertEquals("some words", DropIntake.extract(emptyList(), listOf("  some words "), emptyList()))
        assertEquals("https://t.com/x", DropIntake.extract(emptyList(), listOf(" https://t.com/x "), listOf("""<a href="https://h.com">h</a>""")))
        // A dragged anchor: its label is the plain text, its address is what is opened.
        assertEquals("https://h.com", DropIntake.extract(emptyList(), listOf("Example"), listOf("""<a href="https://h.com">Example</a>""")))
        assertEquals("a b", DropIntake.extract(emptyList(), listOf("a b"), listOf("<b>no link</b>")))
        assertEquals("https://h.com", DropIntake.extract(emptyList(), listOf("   "), listOf("""<a href="https://h.com">h</a>""")))
        assertNull(DropIntake.extract(emptyList(), emptyList(), emptyList()))
    }

    @Test fun overlongTextIsCut() {
        val long = "a".repeat(5000)
        assertEquals(DropIntake.MAX_CHARS, DropIntake.extract(emptyList(), listOf(long), emptyList())!!.length)
    }

    @Test fun contentAddressesNeedThePermissions() {
        assertTrue(DropIntake.needsPermissions(listOf("https", "content")))
        assertFalse(DropIntake.needsPermissions(listOf("https", null)))
        assertFalse(DropIntake.needsPermissions(emptyList()))
    }

    @Test fun selectionLooksLikeALink() {
        assertEquals("https://a.com/x", DropIntake.linkIn(" https://a.com/x "))
        assertEquals("https://example.com/path", DropIntake.linkIn("example.com/path"))
        assertNull(DropIntake.linkIn("hello world"))
        assertNull(DropIntake.linkIn("word"))
        assertNull(DropIntake.linkIn("javascript:alert(1)"))
        assertNull(DropIntake.linkIn(""))
    }
}

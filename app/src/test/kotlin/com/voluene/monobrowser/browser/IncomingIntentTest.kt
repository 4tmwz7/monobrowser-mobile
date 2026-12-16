package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class IncomingIntentTest {
    @Test fun view() {
        assertEquals(IncomingRequest.Open("https://a.com/x"), IncomingIntent.parse("android.intent.action.VIEW", "https://a.com/x", null))
        assertEquals(IncomingRequest.None, IncomingIntent.parse("android.intent.action.VIEW", "file:///sdcard/a.html", null))
        assertEquals(IncomingRequest.None, IncomingIntent.parse("android.intent.action.VIEW", null, null))
    }

    @Test fun viewWithATypeOpensTheAddress() {
        for (type in listOf("text/html", "text/plain", "application/xhtml+xml", "application/vnd.wap.xhtml+xml")) {
            assertEquals(IncomingRequest.Open("https://a.com/x"), IncomingIntent.parse("android.intent.action.VIEW", "https://a.com/x", null, type = type))
        }
        assertEquals(IncomingRequest.None, IncomingIntent.parse("android.intent.action.VIEW", null, "https://a.com", type = "text/plain"))
    }

    @Test fun viewOfAContentFile() {
        val uri = "content://com.example.files/doc/1"
        assertEquals(IncomingRequest.OpenContent(uri, "text/html"), IncomingIntent.parse("android.intent.action.VIEW", uri, null, type = "text/html"))
        assertEquals(IncomingRequest.OpenContent(uri, "text/plain; charset=utf-8"), IncomingIntent.parse("android.intent.action.VIEW", uri, null, type = "text/plain; charset=utf-8"))
        assertEquals(IncomingRequest.OpenContent(uri, null), IncomingIntent.parse("android.intent.action.VIEW", uri, null))
        // Wildcards match the manifest; an unsupported file is refused by the reader, with a message.
        for (type in listOf("*/*", "text/*", "application/pdf")) {
            assertEquals(IncomingRequest.OpenContent(uri, type), IncomingIntent.parse("android.intent.action.VIEW", uri, null, type = type))
        }
        assertEquals(IncomingRequest.None, IncomingIntent.parse("android.intent.action.VIEW", "file:///data/data/x/a.html", null, type = "text/html"))
    }

    @Test fun sharedTextWithALinkOpensTheLink() {
        assertEquals(
            IncomingRequest.Open("https://example.com/article?id=1"),
            IncomingIntent.parse("android.intent.action.SEND", null, "Look at this (https://example.com/article?id=1). Cool!"),
        )
    }

    @Test fun plainTextIsSearched() {
        assertEquals(IncomingRequest.Open("pierogi ruskie przepis"), IncomingIntent.parse("android.intent.action.PROCESS_TEXT", null, "  pierogi\nruskie   przepis "))
        assertEquals(IncomingRequest.Open("kotlin"), IncomingIntent.parse("android.intent.action.WEB_SEARCH", null, "kotlin"))
        assertEquals(IncomingRequest.None, IncomingIntent.parse("android.intent.action.SEND", null, "   "))
    }

    @Test fun shortcuts() {
        assertEquals(IncomingRequest.NewTab(false), IncomingIntent.parse(IncomingIntent.ACTION_NEW_TAB, null, null))
        assertEquals(IncomingRequest.NewTab(true), IncomingIntent.parse(IncomingIntent.ACTION_NEW_PRIVATE_TAB, null, null))
        assertEquals(IncomingRequest.None, IncomingIntent.parse("android.intent.action.MAIN", null, null))
    }

    @Test fun widgetSearch() {
        assertEquals(IncomingRequest.NewTab(isPrivate = false, focusAddress = true), IncomingIntent.parse(IncomingIntent.ACTION_SEARCH, null, null))
        assertEquals(IncomingRequest.NewTab(isPrivate = true, focusAddress = true), IncomingIntent.parse(IncomingIntent.ACTION_SEARCH_PRIVATE, null, null))
    }

    @Test fun widgetActions() {
        assertEquals(IncomingRequest.ReopenClosed, IncomingIntent.parse(IncomingIntent.ACTION_REOPEN_CLOSED, null, null))
        assertEquals(IncomingRequest.NewNote, IncomingIntent.parse(IncomingIntent.ACTION_NEW_NOTE, null, null))
        assertEquals(IncomingRequest.OpenNote("n-abc-1"), IncomingIntent.parse(IncomingIntent.ACTION_OPEN_NOTE, null, null, "n-abc-1"))
        assertEquals(IncomingRequest.OpenArticle("0123456789abcdef01234567"), IncomingIntent.parse(IncomingIntent.ACTION_OPEN_ARTICLE, null, null, "0123456789abcdef01234567"))
    }

    @Test fun widgetIdsAreChecked() {
        // A bad id falls back to the list instead of opening anything.
        assertEquals(IncomingRequest.OpenScreen(InternalPage.NOTES), IncomingIntent.parse(IncomingIntent.ACTION_OPEN_NOTE, null, null, "../x"))
        assertEquals(IncomingRequest.OpenScreen(InternalPage.NOTES), IncomingIntent.parse(IncomingIntent.ACTION_OPEN_NOTE, null, null, null))
        assertEquals(IncomingRequest.OpenScreen(InternalPage.READING_LIST), IncomingIntent.parse(IncomingIntent.ACTION_OPEN_ARTICLE, null, null, "not-hex"))
    }

    @Test fun widgetsOpenOnlyTheirOwnScreens() {
        assertEquals(IncomingRequest.OpenScreen(InternalPage.DOWNLOADS), IncomingIntent.parse(IncomingIntent.ACTION_OPEN_SCREEN, null, null, "downloads"))
        assertEquals(IncomingRequest.OpenScreen(InternalPage.READING_LIST), IncomingIntent.parse(IncomingIntent.ACTION_OPEN_SCREEN, null, null, "reading-list"))
        assertEquals(IncomingRequest.None, IncomingIntent.parse(IncomingIntent.ACTION_OPEN_SCREEN, null, null, "settings"))
        assertEquals(IncomingRequest.None, IncomingIntent.parse(IncomingIntent.ACTION_OPEN_SCREEN, null, null, null))
    }
}

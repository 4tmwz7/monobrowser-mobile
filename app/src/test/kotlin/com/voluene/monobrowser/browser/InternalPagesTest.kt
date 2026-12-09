package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InternalPagesTest {
    private fun page(p: InternalPage) = InternalTarget.Page(p)

    @Test
    fun knownPagesParse() {
        assertEquals(page(InternalPage.SETTINGS), InternalPages.parse("monobrowser://settings"))
        assertEquals(page(InternalPage.HISTORY), InternalPages.parse("monobrowser://history"))
        assertEquals(page(InternalPage.BOOKMARKS), InternalPages.parse("monobrowser://bookmarks"))
        assertEquals(page(InternalPage.DOWNLOADS), InternalPages.parse("monobrowser://downloads"))
        assertEquals(page(InternalPage.NOTES), InternalPages.parse("monobrowser://notes"))
        assertEquals(page(InternalPage.READING_LIST), InternalPages.parse("monobrowser://reading-list"))
        assertEquals(page(InternalPage.NEW_TAB), InternalPages.parse("monobrowser://new-tab"))
    }

    @Test
    fun parsingIgnoresCaseSpacesSlashQueryAndFragment() {
        assertEquals(page(InternalPage.SETTINGS), InternalPages.parse("  MonoBrowser://Settings/  "))
        assertEquals(page(InternalPage.HISTORY), InternalPages.parse("monobrowser://history?q=x#top"))
    }

    @Test
    fun unknownAndEmptyNamesAreUnknownNotSearch() {
        assertEquals(InternalTarget.Unknown("foo"), InternalPages.parse("monobrowser://foo"))
        assertEquals(InternalTarget.Unknown(""), InternalPages.parse("monobrowser://"))
        assertEquals(InternalTarget.Unknown("settings/x"), InternalPages.parse("monobrowser://settings/x"))
    }

    @Test
    fun otherInputIsNotInternal() {
        assertNull(InternalPages.parse("https://example.com"))
        assertNull(InternalPages.parse("settings"))
        assertNull(InternalPages.parse("https://monobrowser://settings"))
        // A URL glued to the scheme is recovered by UrlUtils, not treated as an internal page.
        assertNull(InternalPages.parse("monobrowser://settingshttps://example.com"))
    }

    @Test
    fun everyPageHasItsOwnAddressThatParsesBack() {
        InternalPage.entries.forEach { assertEquals(page(it), InternalPages.parse(it.address)) }
        assertEquals(InternalPage.entries.size, InternalPage.entries.map { it.slug }.toSet().size)
    }

    @Test
    fun suggestionsByPrefix() {
        assertEquals(InternalPage.entries.toList(), InternalPages.suggest("monobrowser:"))
        assertEquals(InternalPage.entries.toList(), InternalPages.suggest("monobrowser://"))
        assertEquals(listOf(InternalPage.SETTINGS), InternalPages.suggest("monobrowser://se"))
        assertEquals(listOf(InternalPage.NOTES, InternalPage.NEW_TAB), InternalPages.suggest("MONOBROWSER://n"))
        assertTrue(InternalPages.suggest("monobrowser://zzz").isEmpty())
        // Ordinary text containing "mono" is a search, not a list of internal pages.
        assertTrue(InternalPages.suggest("mono").isEmpty())
        assertTrue(InternalPages.suggest("monobrowser").isEmpty())
    }
}

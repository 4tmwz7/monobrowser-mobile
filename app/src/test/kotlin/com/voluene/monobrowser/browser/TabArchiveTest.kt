package com.voluene.monobrowser.browser

import com.voluene.monobrowser.data.ArchivedTab
import com.voluene.monobrowser.data.SessionCodec
import com.voluene.monobrowser.data.SessionData
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.SettingsCodec
import org.junit.Assert.assertEquals
import org.junit.Test

class TabArchiveTest {
    private val now = 100 * TabArchive.DAY_MS

    private fun tab(id: Long, daysAgo: Int = 40, url: String = "https://s$id.com/", isPrivate: Boolean = false, pinned: Boolean = false) =
        TabArchive.Candidate(id, url, isPrivate, pinned, now - daysAgo * TabArchive.DAY_MS)

    @Test fun neverArchivesByDefault() {
        assertEquals(0, AppSettings().archiveTabsAfterDays)
        assertEquals(emptyList<Long>(), TabArchive.select(listOf(tab(1)), now, 0, emptySet()))
    }

    @Test fun onlyTabsOlderThanTheLimit() {
        val tabs = listOf(tab(1, daysAgo = 6), tab(2, daysAgo = 7), tab(3, daysAgo = 8))
        assertEquals(listOf(2L, 3L), TabArchive.select(tabs, now, 7, emptySet()))
        assertEquals(listOf(1L, 2L, 3L), TabArchive.select(tabs, now, 1, emptySet()))
        assertEquals(emptyList<Long>(), TabArchive.select(tabs, now, 30, emptySet()))
    }

    @Test fun activePinnedPrivateAndPlayingTabsStay() {
        val tabs = listOf(tab(1), tab(2, pinned = true), tab(3, isPrivate = true), tab(4), tab(5))
        assertEquals(listOf(5L), TabArchive.select(tabs, now, 7, visible = setOf(1L), playing = setOf(4L)))
    }

    @Test fun blankPagesAndTabsOfUnknownAgeStay() {
        val tabs = listOf(
            tab(1, url = ""), tab(2, url = "about:blank"), tab(3).copy(lastActiveAt = 0),
            tab(4, daysAgo = -3), // the clock was set back
        )
        assertEquals(emptyList<Long>(), TabArchive.select(tabs, now, 1, emptySet()))
    }

    @Test fun theArchiveKeepsTheNewestEntryOfAnAddressAndIsCapped() {
        val old = ArchivedTab("https://a.com/", "old", 1)
        val fresh = ArchivedTab("https://a.com/", "new", 2)
        assertEquals(listOf(fresh), TabArchive.add(listOf(old), listOf(fresh)))
        val many = (1..SessionCodec.MAX_ARCHIVED + 5).map { ArchivedTab("https://s$it.com/", "", it.toLong()) }
        val capped = TabArchive.add(many, listOf(fresh))
        assertEquals(SessionCodec.MAX_ARCHIVED, capped.size)
        assertEquals(fresh, capped.first())
    }

    @Test fun backupImportMergesOrReplaces() {
        val a = ArchivedTab("https://a.com/", "a", 1)
        val b = ArchivedTab("https://b.com/", "b", 2)
        assertEquals(listOf(b, a), TabArchive.merge(listOf(a), listOf(b), replace = false))
        assertEquals(listOf(b), TabArchive.merge(listOf(a), listOf(b), replace = true))
        // A backup from before the archive leaves ours alone.
        assertEquals(listOf(a), TabArchive.merge(listOf(a), emptyList(), replace = true))
    }

    @Test fun theSessionFileStoresTheArchive() {
        val data = SessionData(
            archived = listOf(
                ArchivedTab("https://a.com/", "A", 5), ArchivedTab("file:///x", "bad", 6), ArchivedTab("https://a.com/", "again", 4),
            ),
        )
        assertEquals(listOf(ArchivedTab("https://a.com/", "A", 5)), SessionCodec.decode(SessionCodec.encode(data))!!.archived)
        // A file from before the archive.
        val old = SessionCodec.decode("""{"version":5,"tabs":[{"id":1,"url":"https://a.com/"}]}""")!!
        assertEquals(emptyList<ArchivedTab>(), old.archived)
        assertEquals(0L, old.tabs.single().lastActiveAt)
    }

    @Test fun settingAcceptsOnlyItsChoices() {
        assertEquals(30, SettingsCodec.sanitize(AppSettings(archiveTabsAfterDays = 30)).archiveTabsAfterDays)
        assertEquals(0, SettingsCodec.sanitize(AppSettings(archiveTabsAfterDays = 3)).archiveTabsAfterDays)
        assertEquals(0, SettingsCodec.decode("{}")!!.archiveTabsAfterDays)
    }
}

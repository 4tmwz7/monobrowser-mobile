package com.voluene.monobrowser.backup

import com.voluene.monobrowser.data.PersistedTab
import com.voluene.monobrowser.data.SessionCodec
import com.voluene.monobrowser.data.SessionData
import com.voluene.monobrowser.data.Workspace
import com.voluene.monobrowser.data.WorkspaceOps
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.SiteZoomData
import com.voluene.monobrowser.settings.SiteZoomEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCodecTest {
    private val session = SessionData(
        tabs = listOf(
            PersistedTab(1, "https://a.com/", "A"),
            PersistedTab(2, "https://b.com/", "B", workspaceId = "w1", pinned = true),
            PersistedTab(3, "https://secret.com/", "S", isPrivate = true),
        ),
        activeTabId = 1, nextTabId = 4,
        workspaces = listOf(WorkspaceOps.main(), Workspace("w1", "Work", "W")),
    )

    @Test fun roundTripKeepsEverySectionAndDropsDeviceOnlyAndPrivateData() {
        val settings = AppSettings(syncUri = "content://x", startBackground = 5, httpsOnly = true, customFilterLists = listOf("https://lists.example.com/f.txt"))
        val file = BackupFile(
            createdAt = 42, appVersion = "0.3.0",
            settings = BackupCodec.exportSettings(settings),
            session = BackupCodec.exportSession(session),
            history = listOf(BackupVisit("https://a.com/", "A", 10)),
            notes = mapOf("n-1" to "# Note #tag"),
            adblockExceptions = listOf("example.com"),
            siteThemes = mapOf("dark.com" to "dark"),
            siteZoom = BackupCodec.exportSiteZoom(SiteZoomData(mapOf("z.com" to SiteZoomEntry(textZoom = 130), "p.com" to SiteZoomEntry(pageZoom = 50), "q.com" to SiteZoomEntry(pageZoom = 5000)))),
            userscripts = listOf(BackupUserscript("// script", enabled = false)),
            adblockUserRules = "||ads.com^\n",
        )
        val read = BackupCodec.read(BackupCodec.encode(file)) as BackupRead.Ok
        val c = read.content
        assertEquals(42L, c.createdAt)
        assertEquals("", c.settings!!.syncUri)
        assertEquals(0L, c.settings!!.startBackground)
        assertTrue(c.settings!!.httpsOnly)
        assertEquals(listOf("https://lists.example.com/f.txt"), c.settings!!.customFilterLists)
        assertEquals(listOf(1L, 2L).sorted(), c.session!!.tabs.map { it.id }.sorted())
        assertTrue(c.session!!.tabs.none { it.isPrivate })
        assertEquals(1, c.history!!.size)
        assertEquals("# Note #tag", c.notes!!["n-1"])
        assertEquals(listOf("example.com"), c.adblockExceptions)
        assertEquals(mapOf("dark.com" to "dark"), c.siteThemes)
        assertEquals(130, c.siteZoom!!.sites["z.com"]!!.textZoom)
        assertEquals(50, c.siteZoom!!.sites["p.com"]!!.pageZoom)
        assertEquals(300, c.siteZoom!!.sites["q.com"]!!.pageZoom) // sanitized
        assertEquals(false, c.userscripts!!.single().enabled)
        assertEquals("||ads.com^\n", c.adblockUserRules)
    }

    @Test fun missingSectionsStayNull() {
        val c = (BackupCodec.read("""{"format":"monobrowser-mobile-backup","version":1}""") as BackupRead.Ok).content
        assertNull(c.settings); assertNull(c.session); assertNull(c.history); assertNull(c.notes)
    }

    @Test fun rejectsOtherFilesAndNewerVersions() {
        assertEquals(BackupRead.NotABackup, BackupCodec.read("not json"))
        assertEquals(BackupRead.NotABackup, BackupCodec.read("""{"bookmarks":[]}"""))
        assertEquals(BackupRead.NotABackup, BackupCodec.read("""{"format":"monobrowser-mobile-backup"}"""))
        assertEquals(BackupRead.TooNew(2), BackupCodec.read("""{"format":"monobrowser-mobile-backup","version":2}"""))
    }

    @Test fun invalidEntriesAreDropped() {
        val text = """{"format":"monobrowser-mobile-backup","version":1,
            "history":[{"url":"javascript:alert(1)","visitedAt":5},{"url":"https://ok.com/","visitedAt":6},{"url":"https://no-time.com/","visitedAt":0}],
            "notes":{"../evil":"x","n-ok":"fine"},
            "siteThemes":{"Bad Host!":"dark","ok.com":"purple","good.com":"light"}}"""
        val c = (BackupCodec.read(text) as BackupRead.Ok).content
        assertEquals(listOf("https://ok.com/"), c.history!!.map { it.url })
        assertEquals(setOf("n-ok"), c.notes!!.keys)
        assertEquals(mapOf("good.com" to "light"), c.siteThemes)
    }

    @Test fun importedSettingsKeepThisDevicesSyncAndImage() {
        val current = AppSettings(syncUri = "content://mine", startBackground = 7, onboardingDone = true)
        val incoming = AppSettings(syncUri = "", startBackground = 0, httpsOnly = true, onboardingDone = false)
        val out = BackupCodec.importedSettings(current, incoming)
        assertEquals("content://mine", out.syncUri)
        assertEquals(7L, out.startBackground)
        assertTrue(out.httpsOnly)
        assertTrue(out.onboardingDone)
    }

    @Test fun mergeSessionAddsNewWorkspacesAndTabsWithFreshIds() {
        val ours = listOf(WorkspaceOps.main())
        val ourTabs = listOf(PersistedTab(10, "https://a.com/", "A"))
        val (workspaces, added) = BackupCodec.mergeSession(ours, ourTabs, session, nextId = 11, replace = false)
        assertEquals(listOf(WorkspaceOps.MAIN_ID, "w1"), workspaces.map { it.id })
        // a.com is already open in main; b.com comes in as a new tab in w1.
        assertEquals(listOf("https://b.com/"), added.map { it.url })
        assertEquals(11L, added.single().id)
        assertEquals("w1", added.single().workspaceId)
        assertTrue(added.single().pinned)
    }

    @Test fun replaceSessionTakesTheirsWhole() {
        val (workspaces, added) = BackupCodec.mergeSession(listOf(WorkspaceOps.main(), Workspace("mine", "Mine", "M")), listOf(PersistedTab(10, "https://a.com/")), session, 20, replace = true)
        assertEquals(listOf(WorkspaceOps.MAIN_ID, "w1"), workspaces.map { it.id })
        assertEquals(listOf("https://a.com/", "https://b.com/"), added.map { it.url })
        assertEquals(listOf(20L, 21L), added.map { it.id })
    }

    @Test fun mergeWithMoreTabsThanTheLimitAddsNothingAndDoesNotThrow() {
        val ourTabs = (1L..SessionCodec.MAX_TABS + 50L).map { PersistedTab(it, "https://t$it.com/") }
        val (_, added) = BackupCodec.mergeSession(listOf(WorkspaceOps.main()), ourTabs, session, nextId = 9_000, replace = false)
        assertTrue(added.isEmpty())
        val (_, full) = BackupCodec.mergeSession(listOf(WorkspaceOps.main()), (1L..SessionCodec.MAX_TABS).map { PersistedTab(it, "https://t$it.com/") }, session, 9_000, replace = false)
        assertTrue(full.isEmpty())
    }

    @Test fun replaceIdsStartAfterTheReservedPlaceholder() {
        // TabManager opens the blank placeholder first (id 20), then hands the next free id to the merge.
        val placeholder = 20L
        val (_, added) = BackupCodec.mergeSession(listOf(WorkspaceOps.main()), listOf(PersistedTab(10, "https://a.com/")), session, placeholder + 1, replace = true)
        assertTrue(added.none { it.id == placeholder })
        assertEquals(added.size, added.map { it.id }.toSet().size)
        assertEquals(listOf(21L, 22L), added.map { it.id })
    }

    @Test fun collectionsAreCapped() {
        val hosts = (1..6_000).map { "h$it.com" }
        val text = BackupCodec.encode(
            BackupFile(
                adblockExceptions = hosts,
                siteThemes = hosts.associateWith { "dark" },
                bookmarks = BackupCodec.exportBookmarks(
                    com.voluene.monobrowser.data.BookmarkData(
                        nextId = 10,
                        bookmarks = listOf(
                            com.voluene.monobrowser.data.Bookmark(1, "https://ok.com/"),
                            com.voluene.monobrowser.data.Bookmark(2, "javascript:alert(1)"),
                        ),
                    ),
                ),
            ),
        )
        val c = (BackupCodec.read(text) as BackupRead.Ok).content
        assertEquals(BackupCodec.MAX_ADBLOCK_EXCEPTIONS, c.adblockExceptions!!.size)
        assertEquals(BackupCodec.MAX_SITE_THEMES, c.siteThemes!!.size)
        assertEquals(listOf("https://ok.com/"), c.bookmarks!!.bookmarks.map { it.url })
    }

    @Test fun readsFromAStreamWithASizeLimit() {
        val text = BackupCodec.encode(BackupFile(notes = mapOf("n-1" to "x".repeat(10_000))))
        val ok = BackupCodec.read(text.byteInputStream()) as BackupRead.Ok
        assertEquals(10_000, ok.content.notes!!["n-1"]!!.length)
        assertEquals(BackupRead.NotABackup, BackupCodec.read(text.byteInputStream(), maxBytes = 1_000))
        assertEquals(BackupRead.NotABackup, BackupCodec.read("garbage".byteInputStream()))
    }

    @Test fun exportNeverWritesAFileTheImportRefuses() {
        val file = BackupFile(notes = mapOf("n-1" to "zażółć ".repeat(2_000)), history = listOf(BackupVisit("https://a.com/", "Ą", 1)))
        val bytes = BackupCodec.encodeLimited(file)!!
        // Same bytes as the plain encoding (UTF-8), and the import reads them back.
        assertTrue(bytes.contentEquals(BackupCodec.encode(file).toByteArray(Charsets.UTF_8)))
        assertTrue(BackupCodec.read(bytes.inputStream()) is BackupRead.Ok)
        // Exactly at the limit: still exported and still imported with the same limit.
        val limit = bytes.size.toLong()
        assertTrue(BackupCodec.encodeLimited(file, maxBytes = limit) != null)
        assertTrue(BackupCodec.read(bytes.inputStream(), maxBytes = limit) is BackupRead.Ok)
        // One byte over: the import would refuse it, so the export gives nothing.
        assertNull(BackupCodec.encodeLimited(file, maxBytes = limit - 1))
        assertEquals(BackupRead.NotABackup, BackupCodec.read(bytes.inputStream(), maxBytes = limit - 1))
    }

    @Test fun versionZeroIsNotABackup() {
        assertEquals(BackupRead.NotABackup, BackupCodec.read("""{"format":"monobrowser-mobile-backup","version":0}"""))
        assertEquals(BackupRead.NotABackup, BackupCodec.read("""{"format":"monobrowser-mobile-backup","version":-3}"""))
    }

    @Test fun mergeNotesKeepsBothVersionsOfAChangedNote() {
        var n = 0
        val out = BackupCodec.mergeNotes(
            existing = mapOf("a" to "same", "b" to "ours"),
            incoming = mapOf("a" to "same", "b" to "theirs", "c" to "new", "d" to " "),
        ) { "copy-${n++}" }
        assertEquals(mapOf("copy-0" to "theirs", "c" to "new"), out)
    }

    @Test fun mergeVisitsAndRules() {
        val visits = listOf(BackupVisit("https://a.com/", "", 1), BackupVisit("https://a.com/", "", 2), BackupVisit("https://a.com/", "", 2))
        assertEquals(listOf(2L), BackupCodec.newVisits(setOf("https://a.com/" to 1L), visits).map { it.visitedAt })
        assertEquals("||a^\n||b^\n", BackupCodec.mergeRules("||a^\n", "||b^\n||a^"))
        assertEquals("||a^\n", BackupCodec.mergeRules("||a^\n", "||a^"))
    }

    @Test fun highlightsRoundTripAndAreValidatedOnRead() {
        val page = com.voluene.monobrowser.highlights.PageHighlights(
            "example.com/a", "https://example.com/a", "T", "n-1",
            listOf(com.voluene.monobrowser.highlights.Highlight("h1", "quote", "p", "s", "note", 5)), 9,
        )
        val data = com.voluene.monobrowser.highlights.HighlightData(pages = listOf(page))
        val file = BackupFile(highlights = BackupCodec.exportHighlights(data))
        val read = BackupCodec.read(BackupCodec.encode(file)) as BackupRead.Ok
        assertEquals(data, read.content.highlights)
        // a backup without the section leaves highlights alone
        assertNull((BackupCodec.read(BackupCodec.encode(BackupFile())) as BackupRead.Ok).content.highlights)
        // a page whose key does not match its address is dropped
        val bad = BackupFile(highlights = BackupCodec.exportHighlights(data.copy(pages = listOf(page.copy(key = "evil.com/")))))
        assertEquals(0, (BackupCodec.read(BackupCodec.encode(bad)) as BackupRead.Ok).content.highlights!!.pages.size)
    }

    @Test fun longSyncedNoteSurvivesBackupRoundTrip() {
        val long = "x".repeat(com.voluene.monobrowser.notes.NoteText.MAX_CHARS + 500)
        val file = BackupFile(notes = mapOf("n-long" to long))
        val read = BackupCodec.read(BackupCodec.encode(file)) as BackupRead.Ok
        assertEquals(long, read.content.notes?.get("n-long"))
    }
}

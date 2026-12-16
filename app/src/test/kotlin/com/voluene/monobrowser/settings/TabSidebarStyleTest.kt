package com.voluene.monobrowser.settings

import com.voluene.monobrowser.backup.BackupCodec
import com.voluene.monobrowser.backup.BackupFile
import com.voluene.monobrowser.backup.BackupRead
import com.voluene.monobrowser.ui.tabs.TabSidebarLayout
import org.junit.Assert.assertEquals
import org.junit.Test

class TabSidebarStyleTest {
    @Test fun gridIsTheDefaultAlsoForExistingSettings() {
        assertEquals(TabSidebarStyle.GRID, AppSettings().tabSidebarStyle)
        assertEquals(TabSidebarStyle.GRID, SettingsCodec.decode("""{"version":1,"tabBar":"SIDE"}""")!!.tabSidebarStyle)
    }

    @Test fun everyStyleSurvivesTheCodec() {
        for (style in TabSidebarStyle.entries) {
            val s = AppSettings(tabSidebarStyle = style)
            assertEquals(s, SettingsCodec.decode(SettingsCodec.encode(s)))
        }
    }

    @Test fun anUnknownValueFallsBackToTheGrid() {
        assertEquals(TabSidebarStyle.GRID, SettingsCodec.decode("""{"tabSidebarStyle":"MOSAIC"}""")!!.tabSidebarStyle)
        assertEquals(TabSidebarStyle.ROWS, SettingsCodec.decode("""{"tabSidebarStyle":"ROWS"}""")!!.tabSidebarStyle)
    }

    @Test fun theStyleTravelsInABackup() {
        val s = AppSettings(tabSidebarStyle = TabSidebarStyle.LARGE)
        val file = BackupFile(createdAt = 1, settings = BackupCodec.exportSettings(s))
        val read = BackupCodec.read(BackupCodec.encode(file)) as BackupRead.Ok
        val imported = BackupCodec.importedSettings(AppSettings(), read.content.settings!!)
        assertEquals(TabSidebarStyle.LARGE, imported.tabSidebarStyle)
    }

    @Test fun onlyTheGridHasTwoColumns() {
        assertEquals(listOf(2, 1, 1), TabSidebarStyle.entries.map(TabSidebarLayout::columns))
    }

    @Test fun theListOpensAtTheActiveTab() {
        assertEquals(7, TabSidebarLayout.initialIndex(7))
        assertEquals(0, TabSidebarLayout.initialIndex(0))
        assertEquals(0, TabSidebarLayout.initialIndex(-1))
    }

    @Test fun thereIsContextBeforeTheActiveTabWhereItFits() {
        assertEquals(listOf(208, 208, 416), TabSidebarStyle.entries.map { TabSidebarLayout.contextScroll(it, 0, 200, 8, 1000) })
    }

    @Test fun theActiveTabStaysFullyVisibleInALowWindow() {
        assertEquals(50, TabSidebarLayout.contextScroll(TabSidebarStyle.GRID, 0, 200, 8, 250))
        assertEquals(0, TabSidebarLayout.contextScroll(TabSidebarStyle.LARGE, 0, 255, 8, 200))
    }

    @Test fun nearTheEndOfTheListWhatIsInViewAlreadyCounts() {
        // At the bottom already: scrolling back would push it out.
        assertEquals(0, TabSidebarLayout.contextScroll(TabSidebarStyle.ROWS, 800, 200, 8, 1000))
        assertEquals(116, TabSidebarLayout.contextScroll(TabSidebarStyle.ROWS, 300, 200, 8, 1000))
    }
}

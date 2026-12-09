package com.voluene.monobrowser.ui.tabs

import com.voluene.monobrowser.browser.SplitPair
import com.voluene.monobrowser.browser.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TabMenuTest {
    private fun kinds(
        tab: Tab, activeId: Long = 1, audible: Set<Long> = emptySet(), split: SplitPair? = null, canSplit: Boolean = true,
        workspaces: List<String> = listOf("main"),
    ) = tabMenuItems(tab, activeId, audible, split, canSplit, workspaces).map { it.kind }

    @Test fun plainBackgroundTab() {
        assertEquals(
            listOf(TabMenuKind.SPLIT_OPEN, TabMenuKind.PIN, TabMenuKind.NEVER_SLEEP_OFF, TabMenuKind.CLOSE),
            kinds(Tab(2)),
        )
    }

    @Test fun theActiveTabAloneHasNothingToPairWith() {
        assertFalse(TabMenuKind.SPLIT_OPEN in kinds(Tab(1)))
        // ...unless a split exists (the other pane can be replaced).
        assertEquals(TabMenuKind.SPLIT_OPEN, kinds(Tab(3), activeId = 1, split = SplitPair(1, 2)).first())
    }

    @Test fun tabInTheSplitOffersToCloseIt() {
        assertEquals(TabMenuKind.SPLIT_CLOSE, kinds(Tab(2), split = SplitPair(1, 2)).first())
    }

    @Test fun noSplitEntriesWhereASplitDoesNotFit() {
        assertFalse(kinds(Tab(2), canSplit = false).any { it == TabMenuKind.SPLIT_OPEN || it == TabMenuKind.SPLIT_CLOSE })
    }

    @Test fun muteOnlyWithSoundOrWhenMuted() {
        assertFalse(TabMenuKind.MUTE in kinds(Tab(2)))
        assertEquals(true, TabMenuKind.MUTE in kinds(Tab(2), audible = setOf(2)))
        assertEquals(true, TabMenuKind.UNMUTE in kinds(Tab(2, muted = true)))
    }

    @Test fun pinnedAndPrivateTabsNeverOfferNeverSleep() {
        assertFalse(kinds(Tab(2, pinned = true)).any { it == TabMenuKind.NEVER_SLEEP_ON || it == TabMenuKind.NEVER_SLEEP_OFF })
        assertFalse(kinds(Tab(2, isPrivate = true)).any { it == TabMenuKind.NEVER_SLEEP_ON || it == TabMenuKind.NEVER_SLEEP_OFF })
        assertEquals(true, TabMenuKind.UNPIN in kinds(Tab(2, pinned = true)))
        assertEquals(true, TabMenuKind.NEVER_SLEEP_ON in kinds(Tab(2, neverSleep = true)))
    }

    @Test fun otherWorkspacesToMoveTo() {
        val items = tabMenuItems(Tab(2, workspaceId = "main"), 1, emptySet(), null, false, listOf("main", "work", "play"))
        assertEquals(listOf("work", "play"), items.filter { it.kind == TabMenuKind.MOVE_TO_WORKSPACE }.map { it.workspaceId })
        assertEquals(TabMenuKind.CLOSE, items.last().kind)
    }

    @Test fun devicesRowsComeBeforeMovingAndClosing() {
        val send = com.voluene.monobrowser.handoff.DevicesEntry(com.voluene.monobrowser.handoff.DevicesAction.SEND, "a", "Phone")
        val items = tabMenuItems(Tab(2), 1, emptySet(), null, false, listOf("main", "work"), listOf(send))
        assertEquals(
            listOf(TabMenuKind.PIN, TabMenuKind.NEVER_SLEEP_OFF, TabMenuKind.DEVICE, TabMenuKind.MOVE_TO_WORKSPACE, TabMenuKind.CLOSE),
            items.map { it.kind },
        )
        assertEquals(send, items.first { it.kind == TabMenuKind.DEVICE }.device)
    }

    @Test fun noDevicesRowsByDefault() {
        assertFalse(TabMenuKind.DEVICE in kinds(Tab(2)))
    }
}

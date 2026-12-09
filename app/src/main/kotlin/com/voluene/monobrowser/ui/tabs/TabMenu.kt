package com.voluene.monobrowser.ui.tabs

import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.SplitPair
import com.voluene.monobrowser.browser.Tab
import com.voluene.monobrowser.handoff.DevicesEntry
import com.voluene.monobrowser.ui.browser.MenuEntry
import com.voluene.monobrowser.ui.handoff.devicesMenuEntry

/** The actions of a tab's menu (a card of the tab switcher, a tab of the strip), in display order. */
enum class TabMenuKind { SPLIT_CLOSE, SPLIT_OPEN, PIN, UNPIN, MUTE, UNMUTE, NEVER_SLEEP_ON, NEVER_SLEEP_OFF, MOVE_TO_WORKSPACE,
    /** Send the tab to a paired device (or lead to Settings -> Devices while the feature is off); see [TabMenuItem.device]. */
    DEVICE,
    CLOSE }

/** One entry; [workspaceId] is the target of [TabMenuKind.MOVE_TO_WORKSPACE], [device] the row of [TabMenuKind.DEVICE]. */
data class TabMenuItem(val kind: TabMenuKind, val workspaceId: String? = null, val device: DevicesEntry? = null)

/**
 * What the menu of [tab] offers. One list for the tab switcher's card menu and the tab strip's, so they cannot drift:
 * split view entries only where a split fits, mute only while the tab makes sound (or is muted), "never sleep" not for
 * private or pinned tabs (they never sleep anyway), the other workspaces to move to, close.
 */
fun tabMenuItems(
    tab: Tab,
    activeId: Long,
    audible: Set<Long>,
    split: SplitPair?,
    canSplit: Boolean,
    otherWorkspaceIds: List<String>,
    /** Devices rows for this tab ([com.voluene.monobrowser.handoff.HandoffMenu.tabEntries]; empty for private tabs). */
    devices: List<DevicesEntry> = emptyList(),
): List<TabMenuItem> = buildList {
    if (canSplit) {
        when {
            split != null && tab.id in split -> add(TabMenuItem(TabMenuKind.SPLIT_CLOSE))
            // The active tab alone has nothing to be paired with.
            split != null || tab.id != activeId -> add(TabMenuItem(TabMenuKind.SPLIT_OPEN))
        }
    }
    add(TabMenuItem(if (tab.pinned) TabMenuKind.UNPIN else TabMenuKind.PIN))
    if (tab.id in audible || tab.muted) add(TabMenuItem(if (tab.muted) TabMenuKind.UNMUTE else TabMenuKind.MUTE))
    // Private tabs never sleep (their state cannot be saved), so the toggle is not offered.
    if (!tab.isPrivate && !tab.pinned) add(TabMenuItem(if (tab.neverSleep) TabMenuKind.NEVER_SLEEP_ON else TabMenuKind.NEVER_SLEEP_OFF))
    devices.forEach { add(TabMenuItem(TabMenuKind.DEVICE, device = it)) }
    otherWorkspaceIds.filter { it != tab.workspaceId }.forEach { add(TabMenuItem(TabMenuKind.MOVE_TO_WORKSPACE, it)) }
    add(TabMenuItem(TabMenuKind.CLOSE))
}

/** What the menu's entries run (the same for both surfaces). */
class TabMenuCalls(
    val onOpenSplit: (Long) -> Unit,
    val onCloseSplit: () -> Unit,
    val onSetPinned: (Long, Boolean) -> Unit,
    val onSetMuted: (Long, Boolean) -> Unit,
    val onSetNeverSleep: (Long, Boolean) -> Unit,
    val onMoveToWorkspace: (tabId: Long, workspaceId: String) -> Unit,
    val onClose: (Tab) -> Unit,
    val onDevice: (Tab, DevicesEntry) -> Unit = { _, _ -> },
)

/** The menu entries of [tab]: [tabMenuItems] bound to [calls] and to the workspaces' names. */
fun tabMenuEntries(
    tab: Tab,
    activeId: Long,
    audible: Set<Long>,
    split: SplitPair?,
    canSplit: Boolean,
    workspaces: WorkspaceUiState,
    calls: TabMenuCalls,
    devices: List<DevicesEntry> = emptyList(),
): List<MenuEntry> = tabMenuItems(tab, activeId, audible, split, canSplit, workspaces.workspaces.map { it.id }, devices).map { item ->
    when (item.kind) {
        TabMenuKind.SPLIT_CLOSE -> MenuEntry(R.string.split_close) { calls.onCloseSplit() }
        TabMenuKind.SPLIT_OPEN -> MenuEntry(R.string.split_view) { calls.onOpenSplit(tab.id) }
        TabMenuKind.PIN -> MenuEntry(R.string.tab_pin) { calls.onSetPinned(tab.id, true) }
        TabMenuKind.UNPIN -> MenuEntry(R.string.tab_unpin) { calls.onSetPinned(tab.id, false) }
        TabMenuKind.MUTE -> MenuEntry(R.string.tab_mute) { calls.onSetMuted(tab.id, true) }
        TabMenuKind.UNMUTE -> MenuEntry(R.string.tab_unmute) { calls.onSetMuted(tab.id, false) }
        TabMenuKind.NEVER_SLEEP_ON -> MenuEntry(R.string.tab_never_sleep_on) { calls.onSetNeverSleep(tab.id, false) }
        TabMenuKind.NEVER_SLEEP_OFF -> MenuEntry(R.string.tab_never_sleep_off) { calls.onSetNeverSleep(tab.id, true) }
        TabMenuKind.MOVE_TO_WORKSPACE -> {
            val target = workspaces.workspaces.first { it.id == item.workspaceId }
            MenuEntry(R.string.workspace_move_tab, args = listOf("${monoGlyph(target.icon)} ${workspaces.names[target.id].orEmpty()}")) {
                calls.onMoveToWorkspace(tab.id, target.id)
            }
        }
        TabMenuKind.DEVICE -> {
            val device = item.device ?: DevicesEntry(com.voluene.monobrowser.handoff.DevicesAction.SETTINGS)
            devicesMenuEntry(device) { calls.onDevice(tab, device) }
        }
        TabMenuKind.CLOSE -> MenuEntry(R.string.tab_close) { calls.onClose(tab) }
    }
}

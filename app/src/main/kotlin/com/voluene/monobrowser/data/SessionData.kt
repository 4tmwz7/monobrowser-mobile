package com.voluene.monobrowser.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PersistedTab(
    val id: Long,
    val url: String = "",
    val title: String = "",
    /** Private tabs are never written; the field exists so a stray one can be rejected on load. */
    val isPrivate: Boolean = false,
    /** Excluded from the sleeping-tab policy. */
    val neverSleep: Boolean = false,
    /** Workspace of the tab; files from before workspaces existed load into the main one. */
    val workspaceId: String = WorkspaceOps.MAIN_ID,
    /** "Desktop site" was requested for this tab. */
    val desktopMode: Boolean = false,
    /** Pinned tab (version 3; older files have none). */
    val pinned: Boolean = false,
    /** When the tab was last on screen, wall clock (version 6; 0 = unknown, counts from the next start). */
    val lastActiveAt: Long = 0,
)

/** A tab archived after it was not opened for a while (version 6): only what is needed to open the page again. */
@Serializable
data class ArchivedTab(val url: String, val title: String = "", val archivedAt: Long = 0)

/** A split view of two tabs of one workspace (version 4); ids are tab ids. */
@Serializable
data class PersistedSplit(val leftTabId: Long, val rightTabId: Long, val ratio: Float = 0.5f)

@Serializable
data class ClosedTab(val url: String, val title: String = "")

/**
 * Tabs (in display order), the active tab, the recently-closed stack and the workspaces; stored as `session.json`.
 * Version 2 added workspaces: a version-1 file (no workspace fields) loads into the single main workspace.
 * Version 3 added pinned tabs (`PersistedTab.pinned`, missing = false); the list order is the user's order, with the
 * pinned tabs first (an older or hand-edited file is put in that order by [SessionCodec.sanitize]).
 * Version 4 added the split view of tabs per workspace ([splitByWorkspace]; missing = none, so older files load as before).
 * Version 5 added the order the tabs were used in ([usedOrder]; missing = none).
 * Version 6 added the archive of inactive tabs ([archived]) and `PersistedTab.lastActiveAt`. The archive shares the file
 * with the tabs, so a tab leaves the list and enters the archive in one write.
 */
@Serializable
data class SessionData(
    val version: Int = SessionCodec.VERSION,
    val tabs: List<PersistedTab> = emptyList(),
    val activeTabId: Long = 0,
    val nextTabId: Long = 1,
    val recentlyClosed: List<ClosedTab> = emptyList(),
    val workspaces: List<Workspace> = listOf(WorkspaceOps.main()),
    val currentWorkspaceId: String = WorkspaceOps.MAIN_ID,
    /** Last active tab of every workspace (workspace id -> tab id). */
    val activeTabIdByWorkspace: Map<String, Long> = emptyMap(),
    /** Two tabs side by side, per workspace (workspace id -> pair). Normal tabs only: a private split is never written. */
    val splitByWorkspace: Map<String, PersistedSplit> = emptyMap(),
    /** Tab ids, the most recently used first ("switch to the tab used before", see TabMru). Normal tabs only. */
    val usedOrder: List<Long> = emptyList(),
    /** Archived tabs, the latest first. Normal tabs only. */
    val archived: List<ArchivedTab> = emptyList(),
)

object SessionCodec {
    const val VERSION = 6
    /** Only a bound for a broken file: tabs past it would be lost at the next start, so nobody should ever get there. */
    const val MAX_TABS = 5_000
    const val MAX_RECENTLY_CLOSED = 25
    const val MAX_ARCHIVED = 200
    private const val MAX_URL_LENGTH = 4096
    private const val MAX_TITLE_LENGTH = 300

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** URLs that make sense after a restart (desktop `isRestorableUrl`; empty = a blank new tab). */
    fun isRestorableUrl(url: String): Boolean =
        url.length <= MAX_URL_LENGTH &&
            (url.isEmpty() || url.startsWith("http://", true) || url.startsWith("https://", true) ||
                url.equals("about:blank", true))

    fun encode(data: SessionData): String = json.encodeToString(SessionData.serializer(), sanitize(data))

    /** Null when the text is not a valid session. Invalid tabs are dropped; the result is always consistent. */
    fun decode(text: String): SessionData? =
        runCatching { sanitize(json.decodeFromString(SessionData.serializer(), text)) }.getOrNull()

    fun sanitize(data: SessionData): SessionData {
        val workspaces = WorkspaceOps.normalize(data.workspaces)
        val known = workspaces.map { it.id }.toSet()
        val seen = HashSet<Long>()
        val tabs = com.voluene.monobrowser.browser.TabOrder.normalize(
            data.tabs
                .filter { !it.isPrivate && it.id > 0 && isRestorableUrl(it.url) && seen.add(it.id) }
                .take(MAX_TABS)
                .map {
                    it.copy(
                        title = it.title.take(MAX_TITLE_LENGTH),
                        workspaceId = if (it.workspaceId in known) it.workspaceId else WorkspaceOps.MAIN_ID,
                    )
                },
        ) { it.pinned }
        val closed = data.recentlyClosed
            .filter { it.url.isNotEmpty() && isRestorableUrl(it.url) }
            .take(MAX_RECENTLY_CLOSED)
            .map { it.copy(title = it.title.take(MAX_TITLE_LENGTH)) }
        val maxId = tabs.maxOfOrNull { it.id } ?: 0L
        val activeByWorkspace = data.activeTabIdByWorkspace.filter { (workspaceId, tabId) ->
            tabs.any { it.id == tabId && it.workspaceId == workspaceId }
        }
        var current = if (data.currentWorkspaceId in known) data.currentWorkspaceId else WorkspaceOps.MAIN_ID
        // The active tab decides the current workspace; without a usable one fall back inside the current workspace.
        // 0 = the current workspace has no tab (the caller opens a new one there).
        val activeTab = tabs.firstOrNull { it.id == data.activeTabId }
        val active = if (activeTab != null) {
            current = activeTab.workspaceId
            activeTab.id
        } else {
            activeByWorkspace[current] ?: tabs.lastOrNull { it.workspaceId == current }?.id ?: 0L
        }
        // Both tabs there, different, normal, in the workspace the entry belongs to; the ratio within its range.
        val splits = com.voluene.monobrowser.browser.SplitOps.sanitize(
            splits = data.splitByWorkspace.filterValues { it.leftTabId != it.rightTabId }
                .mapValues { (_, p) -> com.voluene.monobrowser.browser.SplitPair(p.leftTabId, p.rightTabId, p.ratio) },
            tabs = tabs.map { com.voluene.monobrowser.browser.SplitTab(it.id, it.workspaceId, it.isPrivate) },
            knownWorkspaces = known,
        ).mapValues { (_, p) -> PersistedSplit(p.leftId, p.rightId, p.ratio) }
        return SessionData(
            tabs = tabs,
            activeTabId = active,
            nextTabId = maxOf(data.nextTabId, maxId + 1, 1L),
            recentlyClosed = closed,
            workspaces = workspaces,
            currentWorkspaceId = current,
            activeTabIdByWorkspace = activeByWorkspace,
            splitByWorkspace = splits,
            usedOrder = com.voluene.monobrowser.browser.TabMru.retain(data.usedOrder, tabs.map { it.id }.toSet())
                .distinct().take(com.voluene.monobrowser.browser.TabMru.MAX),
            archived = data.archived
                .filter { com.voluene.monobrowser.util.UrlUtils.isHttpUrl(it.url) && isRestorableUrl(it.url) }
                .distinctBy { it.url } // the list is keyed by the address
                .take(MAX_ARCHIVED)
                .map { it.copy(title = it.title.take(MAX_TITLE_LENGTH)) },
        )
    }
}

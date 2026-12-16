package com.voluene.monobrowser.browser

import com.voluene.monobrowser.data.ArchivedTab
import com.voluene.monobrowser.data.SessionCodec
import com.voluene.monobrowser.util.UrlUtils

/**
 * Archive of inactive tabs (`AppSettings.archiveTabsAfterDays`): which open tabs were not looked at for too long, and
 * what happens to the list of archived ones. Pure, unit-tested; [TabManager] applies the results.
 */
object TabArchive {
    const val DAY_MS = 24L * 60 * 60 * 1000

    /** What the selection needs to know about one open tab; [lastActiveAt] = wall clock, 0 = unknown. */
    data class Candidate(val id: Long, val url: String, val isPrivate: Boolean, val pinned: Boolean, val lastActiveAt: Long)

    /**
     * The tabs to archive: not on screen ([visible], which holds the active tab), not pinned (callers pass "never sleep"
     * tabs as pinned: kept like pinned ones), not private, not playing
     * media ([playing]), showing a web page, and not looked at for [days] days. 0 days = never. A tab of unknown age,
     * or one "from the future" (the clock was set back), stays.
     */
    fun select(tabs: List<Candidate>, now: Long, days: Int, visible: Set<Long>, playing: Set<Long> = emptySet()): List<Long> {
        if (days <= 0) return emptyList()
        val age = days * DAY_MS
        return tabs.filter {
            !it.isPrivate && !it.pinned && it.id !in visible && it.id !in playing && UrlUtils.isHttpUrl(it.url) &&
                it.lastActiveAt > 0 && now - it.lastActiveAt >= age
        }.map { it.id }
    }

    /** [added] in front of [archive], one entry per address (the newest), at most [SessionCodec.MAX_ARCHIVED]. */
    fun add(archive: List<ArchivedTab>, added: List<ArchivedTab>): List<ArchivedTab> =
        (added + archive).distinctBy { it.url }.take(SessionCodec.MAX_ARCHIVED)

    /**
     * The archive after a backup import. [replace]: the backup's, unless it has none (a backup from before the archive
     * existed leaves ours alone); merge: both, newest first.
     */
    fun merge(ours: List<ArchivedTab>, theirs: List<ArchivedTab>, replace: Boolean): List<ArchivedTab> = when {
        theirs.isEmpty() -> ours
        replace -> add(emptyList(), theirs)
        else -> add(emptyList(), (ours + theirs).sortedByDescending { it.archivedAt })
    }
}

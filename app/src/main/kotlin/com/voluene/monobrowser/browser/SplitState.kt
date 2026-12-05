package com.voluene.monobrowser.browser

import kotlin.math.abs

/** The two panes of the in-app split view (wide windows: DeX, tablets, an unfolded foldable). */
enum class SplitSide {
    LEFT, RIGHT;

    val opposite: SplitSide get() = if (this == LEFT) RIGHT else LEFT
}

/**
 * Two different tabs side by side and the share of the width the left pane takes. A WebView can have only one parent,
 * so the two ids must differ (enforced here: no code path can build a pair that would fight over one view).
 */
data class SplitPair(val leftId: Long, val rightId: Long, val ratio: Float = SplitOps.DEFAULT_RATIO) {
    init {
        require(leftId != rightId) { "a tab cannot fill both panes" }
    }

    operator fun contains(id: Long): Boolean = id == leftId || id == rightId

    /** The tab in the pane that is not [id]'s (null when [id] is in neither pane). */
    fun other(id: Long): Long? = when (id) {
        leftId -> rightId
        rightId -> leftId
        else -> null
    }

    fun sideOf(id: Long): SplitSide? = when (id) {
        leftId -> SplitSide.LEFT
        rightId -> SplitSide.RIGHT
        else -> null
    }

    fun idAt(side: SplitSide): Long = if (side == SplitSide.LEFT) leftId else rightId

    /** [id] takes the [side] pane; the tab that was there leaves. [id] must not be the other pane's tab. */
    fun replace(side: SplitSide, id: Long): SplitPair =
        if (side == SplitSide.LEFT) copy(leftId = id) else copy(rightId = id)

    fun swap(): SplitPair = copy(leftId = rightId, rightId = leftId)

    fun withRatio(value: Float): SplitPair = copy(ratio = SplitOps.clampRatio(value))
}

/** A tab as the split rules see it (the model stays free of the UI's Tab type). */
data class SplitTab(val id: Long, val workspaceId: String, val isPrivate: Boolean)

/** Pure rules of the split view, unit-tested; [TabManager] only executes them. */
object SplitOps {
    const val DEFAULT_RATIO = 0.5f
    const val MIN_RATIO = 0.25f
    const val MAX_RATIO = 0.75f

    /** The least width of a pane (dp). */
    const val MIN_PANE_DP = 320f

    /** The split is shown on windows at least this wide and tall (dp): two panes of [MIN_PANE_DP] and a divider fit. */
    const val MIN_WIDTH_DP = 720
    const val MIN_HEIGHT_DP = 420

    /** [value] within [MIN_RATIO]..[MAX_RATIO]; anything that is not a number is the default. */
    fun clampRatio(value: Float): Float = if (value.isNaN()) DEFAULT_RATIO else value.coerceIn(MIN_RATIO, MAX_RATIO)

    /**
     * [value] within the ratio range and keeping both panes at least [minPaneDp] wide in a row of [totalDp]. When the
     * row is too narrow for that (two minimum panes do not fit) the ratio range alone decides.
     */
    fun clampRatio(value: Float, totalDp: Float, minPaneDp: Float = MIN_PANE_DP): Float {
        val ratio = clampRatio(value)
        if (totalDp <= 0f || totalDp < 2f * minPaneDp) return ratio
        val low = maxOf(MIN_RATIO, minPaneDp / totalDp)
        val high = minOf(MAX_RATIO, 1f - minPaneDp / totalDp)
        return if (low > high) DEFAULT_RATIO else ratio.coerceIn(low, high)
    }

    /** The ratio after the divider moved by [deltaPx] in a row of [totalPx]. */
    fun dragRatio(start: Float, deltaPx: Float, totalPx: Float): Float =
        if (totalPx <= 0f) start else start + deltaPx / totalPx

    /** [focusedId] on the left, [otherId] on the right; null when they are the same tab. */
    fun open(focusedId: Long, otherId: Long, ratio: Float = DEFAULT_RATIO): SplitPair? =
        if (focusedId == otherId) null else SplitPair(focusedId, otherId, clampRatio(ratio))

    /**
     * [newId] becomes the focused tab. In the pair it is only a change of focus (the pair stays); otherwise it takes
     * the focused pane's place and the other pane stays. [focusedId] not in the pair (or unknown) counts as the left pane.
     */
    fun replaceFocused(pair: SplitPair, focusedId: Long?, newId: Long): SplitPair {
        if (newId in pair) return pair
        val side = focusedId?.let(pair::sideOf) ?: SplitSide.LEFT
        return pair.replace(side, newId)
    }

    /**
     * [newId] takes the pane opposite [anchorId] (a link opened "in split view" beside the page it came from); when
     * [newId] is [anchorId] itself or already the other pane the pair stays. [anchorId] not in the pair: the right pane.
     */
    fun replaceOther(pair: SplitPair, anchorId: Long, newId: Long): SplitPair {
        if (newId == anchorId) return pair
        val anchorSide = pair.sideOf(anchorId)
        if (anchorSide == null) return SplitPair(anchorId, newId, pair.ratio)
        if (pair.idAt(anchorSide.opposite) == newId) return pair
        return pair.replace(anchorSide.opposite, newId)
    }

    /**
     * [newId] takes the pane [id] is in (a tab closing out of its pane, whichever pane has the focus); the pair stays
     * when [id] is in neither pane or [newId] is already one of the two (it would fill both).
     */
    fun replacePane(pair: SplitPair, id: Long, newId: Long): SplitPair {
        val side = pair.sideOf(id) ?: return pair
        if (newId in pair) return pair
        return pair.replace(side, newId)
    }

    fun swap(pair: SplitPair): SplitPair = pair.swap()

    /** The tab that stays when [tabId] leaves [pair] (closed, moved to another workspace): the other pane's; null when [tabId] is not in it. */
    fun survivor(pair: SplitPair, tabId: Long): Long? = pair.other(tabId)

    /** The pair after [tabId] left it: null (unsplit), or the pair itself when [tabId] was not part of it. */
    fun afterTabLeft(pair: SplitPair, tabId: Long): SplitPair? = if (tabId in pair) null else pair

    /** The tabs on screen: both panes while the split [shown] (and the active tab is one of them), else the active tab only. */
    fun visibleIds(activeId: Long, pair: SplitPair?, shown: Boolean): Set<Long> =
        if (pair != null && shown && activeId in pair) setOf(pair.leftId, pair.rightId) else setOf(activeId)

    /**
     * The tab to put beside [activeId] when none was asked for: the most recently used other tab of [candidates] (the
     * tab ids of the workspace, in order); on a tie the nearest one in the list (the one after the active tab first). Null when there is no other tab.
     * [excluded] never qualify (the tab in the floating video window: its WebView belongs to that window).
     */
    fun pickPartner(candidates: List<Long>, activeId: Long, lastUsed: Map<Long, Long>, excluded: Set<Long> = emptySet()): Long? {
        val activeIndex = candidates.indexOf(activeId)
        return candidates.withIndex().filter { it.value != activeId && it.value !in excluded }
            .sortedWith(
                compareByDescending<IndexedValue<Long>> { lastUsed[it.value] ?: -1L }
                    .thenBy { if (activeIndex < 0) it.index else abs(it.index - activeIndex) }
                    .thenBy { if (it.index > activeIndex) 0 else 1 } // the same distance: the one after the active tab
                    .thenBy { it.index },
            )
            .firstOrNull()?.value
    }

    /**
     * The splits that are consistent with [tabs]: both tabs exist, they differ, they are in the workspace the entry is
     * keyed by (a known one, [knownWorkspaces]), and (unless [allowPrivate]) neither is private. The ratio is clamped.
     */
    fun sanitize(
        splits: Map<String, SplitPair>, tabs: List<SplitTab>, knownWorkspaces: Set<String>, allowPrivate: Boolean = false,
    ): Map<String, SplitPair> {
        val byId = tabs.associateBy { it.id }
        val used = HashSet<Long>()
        val out = LinkedHashMap<String, SplitPair>()
        for ((workspace, pair) in splits) {
            if (workspace !in knownWorkspaces || pair.leftId == pair.rightId) continue
            val left = byId[pair.leftId] ?: continue
            val right = byId[pair.rightId] ?: continue
            if (left.workspaceId != workspace || right.workspaceId != workspace) continue
            if (!allowPrivate && (left.isPrivate || right.isPrivate)) continue
            // A tab fills one pane in the whole app (one WebView, one parent).
            if (pair.leftId in used || pair.rightId in used) continue
            used += pair.leftId
            used += pair.rightId
            out[workspace] = pair.copy(ratio = clampRatio(pair.ratio))
        }
        return out
    }
}

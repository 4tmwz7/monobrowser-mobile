package com.voluene.monobrowser.browser

/** What to do with a main-frame navigation of a tab (see [IdentityPolicy]). */
sealed class IdentityDecision {
    /** Load it in the WebView the tab has. */
    data object Stay : IdentityDecision()

    /** Load it in a WebView on [profile]; the tab's WebView is replaced (see [IdentityController]). */
    data class Swap(val profile: String, val identity: String) : IdentityDecision()
}

/**
 * Whether a navigation must move the tab to another WebView profile (pure, unit-tested). A profile is fixed before a
 * WebView's first load, so a top-level navigation to a page of another identity cannot be done in place.
 */
object IdentityPolicy {
    /**
     * [currentProfile]: the profile of the tab's WebView (null = the app's default profile). [targetUrl] the page the
     * tab is about to load. Private tabs keep their one profile; with the feature off (or unsupported) nothing swaps;
     * only http(s) pages have an identity (about:, data:, javascript:, blob:, file: stay where they are); a request
     * that is not a plain GET cannot be replayed in a new WebView, and [exempt] is for a window a page opened (it keeps
     * the opener's profile: `window.opener` and `postMessage` only work inside one profile).
     */
    fun decide(
        enabled: Boolean,
        supported: Boolean,
        isPrivate: Boolean,
        currentProfile: String?,
        targetUrl: String,
        resolver: IdentityResolver,
        method: String = "GET",
        exempt: Boolean = false,
    ): IdentityDecision {
        if (!enabled || !supported || isPrivate || exempt) return IdentityDecision.Stay
        if (!method.equals("GET", ignoreCase = true)) return IdentityDecision.Stay
        val identity = resolver.identityOfUrl(targetUrl) ?: return IdentityDecision.Stay
        val want = ProfileNames.forIdentity(identity)
        return if (want == currentProfile) IdentityDecision.Stay else IdentityDecision.Swap(want, identity)
    }

    /**
     * The profile a tab's WebView is created on when nothing says otherwise (a woken tab, a new tab): the page's own
     * identity with the feature on, the default profile (null) otherwise or for a page without one (a blank tab).
     */
    fun profileFor(enabled: Boolean, supported: Boolean, isPrivate: Boolean, url: String?, resolver: IdentityResolver): String? {
        if (!enabled || !supported || isPrivate) return null
        return resolver.profileOfUrl(url)
    }
}

/**
 * The part of a tab's history that lives in other WebViews. A tab's WebView holds the pages of one identity; a
 * navigation to another identity replaces the WebView, so the tab's whole history is a chain of segments: the live
 * WebView's own back/forward list in the middle, [back] segments behind it and [forward] segments ahead. Each stored
 * segment keeps its [Segment.payload] (the WebView state it was left in, restored into a WebView of its [Segment.profile])
 * and what the history list shows ([Segment.url], [Segment.title]: the page it was left on).
 *
 * Back at the first entry of the live WebView crosses to the nearest back segment (the live one becomes the nearest
 * forward segment), forward at the last entry crosses the other way. A new navigation drops the forward segments, like
 * any browser. [Segment.cut] is the last index of a segment that is still "ahead": when a segment was left by a new
 * navigation from the middle of its list, the entries after it are stale (the WebView still has them) and must not be
 * reachable by Forward. Pure; [S] is the payload (the WebView state bytes in the app).
 */
class TabSegments<S>(private val maxPerSide: Int = MAX_PER_SIDE) {
    data class Segment<S>(val payload: S, val profile: String?, val url: String, val title: String, val cut: Int? = null)

    private val _back = ArrayList<Segment<S>>() // oldest first, nearest last
    private val _forward = ArrayList<Segment<S>>() // nearest first

    /** Segments behind the live WebView, nearest last. */
    val back: List<Segment<S>> get() = _back

    /** Segments ahead of the live WebView, nearest first. */
    val forward: List<Segment<S>> get() = _forward

    /** Last index of the live WebView's list that Forward may reach; null = its whole list. */
    var liveCut: Int? = null
        private set

    val hasBack: Boolean get() = _back.isNotEmpty()
    val hasForward: Boolean get() = _forward.isNotEmpty()
    val isEmpty: Boolean get() = _back.isEmpty() && _forward.isEmpty()

    /** Can the tab go forward: the live WebView can, up to its cut, or a segment lies ahead. */
    fun canGoForward(webViewCanGoForward: Boolean, webViewIndex: Int): Boolean =
        (webViewCanGoForward && (liveCut == null || webViewIndex < liveCut!!)) || hasForward

    /** Can the tab go back: the live WebView can, or a segment lies behind. */
    fun canGoBack(webViewCanGoBack: Boolean): Boolean = webViewCanGoBack || hasBack

    /**
     * The tab moved to a new page of another identity: the live WebView ([current], left on [webViewIndex]) becomes the
     * nearest back segment and whatever was ahead is forgotten.
     */
    fun navigatedAway(current: Segment<S>, webViewIndex: Int) {
        _back += current.copy(cut = webViewIndex)
        _forward.clear()
        liveCut = null
        trim()
    }

    /** A new page was loaded in the live WebView (same identity): what was ahead in other segments is gone. */
    fun newNavigationInLive() {
        _forward.clear()
        liveCut = null
    }

    /**
     * Back across [count] segments (1 = the nearest): returns the segment to restore (null when there are fewer). The
     * live WebView ([current]) and the nearer segments it skips become forward segments, in order.
     */
    fun crossBack(current: Segment<S>, count: Int = 1): Segment<S>? {
        if (count < 1 || count > _back.size) return null
        val start = _back.size - count
        val target = _back[start]
        val skipped = _back.subList(start + 1, _back.size).toList()
        _back.subList(start, _back.size).clear()
        _forward.addAll(0, skipped + current.copy(cut = liveCut))
        liveCut = target.cut
        trim()
        return target
    }

    /** The segment [crossBack] with [count] would restore, without changing anything. */
    fun peekBack(count: Int = 1): Segment<S>? = _back.getOrNull(_back.size - count).takeIf { count >= 1 }

    /** The segment [crossForward] with [count] would restore, without changing anything. */
    fun peekForward(count: Int = 1): Segment<S>? = _forward.getOrNull(count - 1).takeIf { count >= 1 }

    /** Forward across [count] segments (1 = the nearest); the mirror of [crossBack]. */
    fun crossForward(current: Segment<S>, count: Int = 1): Segment<S>? {
        if (count < 1 || count > _forward.size) return null
        val target = _forward[count - 1]
        val skipped = _forward.subList(0, count - 1).toList()
        _forward.subList(0, count).clear()
        _back += current.copy(cut = liveCut)
        _back += skipped
        liveCut = target.cut
        trim()
        return target
    }

    fun clear() {
        _back.clear()
        _forward.clear()
        liveCut = null
    }

    /** The profiles of the stored segments (they must not be pruned while a tab can still go back to them). */
    fun profiles(): Set<String> = (_back + _forward).mapNotNull { it.profile }.toSet()

    private fun trim() {
        while (_back.size > maxPerSide) _back.removeAt(0)
        while (_forward.size > maxPerSide) _forward.removeAt(_forward.size - 1)
    }

    companion object {
        /** Per tab and direction; each segment holds a WebView state of some tens of KB. */
        const val MAX_PER_SIDE = 12
    }
}

/** A profile the app made, as the store remembers it. */
data class IdentityEntry(val name: String, val site: String, val lastUsed: Long)

/** Which profiles to delete: the ones unused for too long, then the least recently used above the limit (pure). */
object IdentityLru {
    const val DAY_MS = 24L * 60 * 60 * 1000

    /**
     * [keepDays] <= 0 and [maxCount] <= 0 mean no limit. A profile in [inUse] (a live WebView, a tab that would wake on
     * it, a segment a tab can go back to) is never returned, even when over the limit.
     */
    fun victims(entries: List<IdentityEntry>, now: Long, maxCount: Int, keepDays: Int, inUse: Set<String>): List<String> {
        val removable = entries.filter { it.name !in inUse }
        val expired = if (keepDays > 0) removable.filter { now - it.lastUsed > keepDays * DAY_MS } else emptyList()
        val expiredNames = expired.map { it.name }.toSet()
        val remaining = entries.filter { it.name !in expiredNames }
        if (maxCount <= 0 || remaining.size <= maxCount) return expired.map { it.name }
        val extra = remaining.size - maxCount
        val lru = remaining.filter { it.name !in inUse }.sortedBy { it.lastUsed }.take(extra)
        return expired.map { it.name } + lru.map { it.name }
    }
}

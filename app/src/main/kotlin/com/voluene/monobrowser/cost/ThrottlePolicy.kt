package com.voluene.monobrowser.cost

/** What the policy knows about one tab with a live WebView. */
data class ThrottleInput(
    val background: Boolean,
    /** Recent share of time the main thread was busy while the tab was hidden (0..1) and its wake-ups per second. */
    val hiddenBusy: Double,
    val hiddenWakesPerSec: Double,
    /** How long the tab has been measured while hidden (without being shown in between), ms. */
    val hiddenObservedMs: Long,
    /** Sound or video is playing (or the floating window shows it). */
    val playingMedia: Boolean,
    /** "Never sleep" or pinned: the user wants the tab to keep running. */
    val keepAlive: Boolean,
    /** The user chose "don't slow this tab". */
    val exempt: Boolean,
    val slowed: Boolean,
)

enum class ThrottleDecision { SLOW, RELEASE, KEEP }

/**
 * Which background tabs to slow down: a hidden tab that keeps the CPU busy ([ON_BUSY]) or wakes up very often
 * ([ON_WAKES_PER_SEC]) for a while ([MIN_OBSERVED_MS]) gets its timers stretched (see [CostScript]: a timer callback runs at
 * most once per [SLOW_INTERVAL_MS]). It is released as soon as it is shown, and never slowed while it plays media, is pinned / "never sleep", or the user exempted it. Pure.
 *
 * What it can do is limited: a hidden page is already kept to about one timer per second by the engine, animation frames
 * do not run, and network, workers, WebAssembly and the like are out of reach - the slowdown helps pages that poll or
 * tick from script.
 */
object ThrottlePolicy {
    const val ON_BUSY = 0.08
    const val ON_WAKES_PER_SEC = 15.0
    const val MIN_OBSERVED_MS = 30_000L
    const val SLOW_INTERVAL_MS = 5_000

    fun decide(t: ThrottleInput): ThrottleDecision {
        // Whatever makes slowing wrong ends it at once.
        if (!t.background || t.playingMedia || t.keepAlive || t.exempt) {
            return if (t.slowed) ThrottleDecision.RELEASE else ThrottleDecision.KEEP
        }
        // Once slowed a tab stays slowed while it is hidden (its numbers are low because of the slowdown, which says
        // nothing about the page): it is released when it is shown, and judged afresh the next time it is hidden.
        if (t.slowed) return ThrottleDecision.KEEP
        if (t.hiddenObservedMs < MIN_OBSERVED_MS) return ThrottleDecision.KEEP
        val greedy = t.hiddenBusy >= ON_BUSY || t.hiddenWakesPerSec >= ON_WAKES_PER_SEC
        return if (greedy) ThrottleDecision.SLOW else ThrottleDecision.KEEP
    }
}

package com.voluene.monobrowser.cost

import org.junit.Assert.assertEquals
import org.junit.Test

class ThrottlePolicyTest {
    private fun input(
        background: Boolean = true, busy: Double = 0.0, wakes: Double = 0.0, observed: Long = 60_000, playing: Boolean = false,
        keepAlive: Boolean = false, exempt: Boolean = false, slowed: Boolean = false,
    ) = ThrottleInput(background, busy, wakes, observed, playing, keepAlive, exempt, slowed)

    @Test fun aBusyHiddenTabIsSlowedAfterItWasObservedLongEnough() {
        assertEquals(ThrottleDecision.SLOW, ThrottlePolicy.decide(input(busy = 0.2)))
        assertEquals(ThrottleDecision.KEEP, ThrottlePolicy.decide(input(busy = 0.2, observed = ThrottlePolicy.MIN_OBSERVED_MS - 1)))
    }

    @Test fun manyWakeupsAloneAreGreedy() {
        assertEquals(ThrottleDecision.SLOW, ThrottlePolicy.decide(input(wakes = 40.0)))
        assertEquals(ThrottleDecision.KEEP, ThrottlePolicy.decide(input(wakes = 3.0, busy = 0.01)))
    }

    @Test fun thresholdsAreInclusive() {
        assertEquals(ThrottleDecision.SLOW, ThrottlePolicy.decide(input(busy = ThrottlePolicy.ON_BUSY)))
        assertEquals(ThrottleDecision.KEEP, ThrottlePolicy.decide(input(busy = ThrottlePolicy.ON_BUSY - 0.001)))
        assertEquals(ThrottleDecision.SLOW, ThrottlePolicy.decide(input(wakes = ThrottlePolicy.ON_WAKES_PER_SEC)))
    }

    @Test fun neverSlowsATabThatShouldRunOn() {
        val greedy = input(busy = 0.9, wakes = 100.0)
        assertEquals(ThrottleDecision.KEEP, ThrottlePolicy.decide(greedy.copy(background = false))) // on screen (also a split pane)
        assertEquals(ThrottleDecision.KEEP, ThrottlePolicy.decide(greedy.copy(playingMedia = true)))
        assertEquals(ThrottleDecision.KEEP, ThrottlePolicy.decide(greedy.copy(keepAlive = true))) // pinned / never sleep
        assertEquals(ThrottleDecision.KEEP, ThrottlePolicy.decide(greedy.copy(exempt = true)))
    }

    @Test fun whateverMakesSlowingWrongReleasesASlowedTab() {
        val slowed = input(busy = 0.9, slowed = true)
        assertEquals(ThrottleDecision.KEEP, ThrottlePolicy.decide(slowed))
        assertEquals(ThrottleDecision.RELEASE, ThrottlePolicy.decide(slowed.copy(background = false)))
        assertEquals(ThrottleDecision.RELEASE, ThrottlePolicy.decide(slowed.copy(playingMedia = true)))
        assertEquals(ThrottleDecision.RELEASE, ThrottlePolicy.decide(slowed.copy(keepAlive = true)))
        assertEquals(ThrottleDecision.RELEASE, ThrottlePolicy.decide(slowed.copy(exempt = true)))
    }

    @Test fun aSlowedTabStaysSlowedWhileHiddenEvenWhenItsNumbersFall() {
        // Its numbers are low because of the slowdown: that says nothing about the page.
        assertEquals(ThrottleDecision.KEEP, ThrottlePolicy.decide(input(busy = 0.0, wakes = 0.0, slowed = true)))
    }
}

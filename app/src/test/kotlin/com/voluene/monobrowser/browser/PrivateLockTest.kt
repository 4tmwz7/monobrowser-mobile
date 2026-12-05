package com.voluene.monobrowser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateLockTest {
    @Test fun locksOnlyAfterTheDelayWithPrivateTabsAndTheSettingOn() {
        assertTrue(PrivateLock.shouldLock(true, true, backgroundAtMs = 1_000, nowMs = 61_000, delaySec = 60))
        assertFalse(PrivateLock.shouldLock(true, true, 1_000, 60_999, 60))
        assertFalse(PrivateLock.shouldLock(false, true, 1_000, 999_000, 60))
        assertFalse(PrivateLock.shouldLock(true, false, 1_000, 999_000, 60))
        // Never in the background (first start): nothing to lock.
        assertFalse(PrivateLock.shouldLock(true, true, 0, 999_000, 0))
        // "Every time": any return locks.
        assertTrue(PrivateLock.shouldLock(true, true, 5_000, 5_000, 0))
    }

    @Test fun secureWindowOnlyWithAPrivatePageAndTheSetting() {
        assertTrue(PrivateLock.secureWindow(true, activePrivate = true, glancePrivate = false))
        assertTrue(PrivateLock.secureWindow(true, activePrivate = false, glancePrivate = true))
        assertFalse(PrivateLock.secureWindow(true, activePrivate = false, glancePrivate = false))
        assertFalse(PrivateLock.secureWindow(false, activePrivate = true, glancePrivate = true))
    }

    @Test fun secureWindowCoversAPrivateFloatingWindowOverANormalTab() {
        assertTrue(PrivateLock.secureWindow(true, activePrivate = false, glancePrivate = false, floatingPrivate = true))
        assertFalse(PrivateLock.secureWindow(false, activePrivate = false, glancePrivate = false, floatingPrivate = true))
    }

    @Test fun lockPaneCoversEveryPrivateSurface() {
        fun covers(locked: Boolean = true, pip: Boolean = false, switcher: Boolean = false, active: Boolean = false, glance: Boolean = false, floating: Boolean = false) =
            PrivateLock.coversScreen(locked, pip, switcher, active, glance, floating)
        assertFalse(covers(locked = false, active = true, glance = true, floating = true))
        assertTrue(covers(active = true))
        assertTrue(covers(glance = true))
        // A private video floating over a normal tab.
        assertTrue(covers(floating = true))
        assertFalse(covers())
        // Picture in picture: the private page (or the floating private video) is covered, never shown.
        assertTrue(covers(pip = true, active = true))
        assertTrue(covers(pip = true, floating = true))
        assertTrue(covers(pip = true, switcher = true, active = true))
        assertFalse(covers(pip = true))
        // The switcher stays usable (it blanks private tabs by itself).
        assertFalse(covers(switcher = true, active = true))
    }

    @Test fun lockedPrivateVideoCannotFloat() {
        assertFalse(PrivateLock.mayFloat(locked = true, tabPrivate = true))
        assertTrue(PrivateLock.mayFloat(locked = true, tabPrivate = false))
        assertTrue(PrivateLock.mayFloat(locked = false, tabPrivate = true))
    }

    @Test fun pictureInPictureTimeCountsAsAway() {
        // In the window since 1 000: going to the background keeps that start.
        assertEquals(1_000L, PrivateLock.awaySince(nowMs = 50_000, pipSinceMs = 1_000, pipCarryMs = 0, pipEndedAtMs = 0))
        // The window was closed right before the activity stopped: still counted from when it opened.
        assertEquals(1_000L, PrivateLock.awaySince(nowMs = 50_500, pipSinceMs = 0, pipCarryMs = 1_000, pipEndedAtMs = 50_000))
        // Long after the window was expanded back: a fresh start.
        assertEquals(90_000L, PrivateLock.awaySince(nowMs = 90_000, pipSinceMs = 0, pipCarryMs = 1_000, pipEndedAtMs = 50_000))
        assertEquals(7_000L, PrivateLock.awaySince(nowMs = 7_000, pipSinceMs = 0, pipCarryMs = 0, pipEndedAtMs = 0))
    }

    @Test fun secureWindowCoversSurfacesListingPrivateTabsOverANormalTab() {
        assertTrue(PrivateLock.secureWindow(true, activePrivate = false, glancePrivate = false, surfacePrivate = true))
        assertFalse(PrivateLock.secureWindow(false, activePrivate = false, glancePrivate = false, surfacePrivate = true))
        // Tab switcher (or its pull-in copy) listing private tabs.
        assertTrue(PrivateLock.surfaceShowsPrivate(true, true, false, false, false))
        assertFalse(PrivateLock.surfaceShowsPrivate(true, false, false, false, false))
        assertFalse(PrivateLock.surfaceShowsPrivate(false, true, false, false, false))
        // Palette with private tabs it can list.
        assertTrue(PrivateLock.surfaceShowsPrivate(false, false, true, true, false))
        assertFalse(PrivateLock.surfaceShowsPrivate(false, false, true, false, false))
        assertFalse(PrivateLock.surfaceShowsPrivate(false, true, false, true, false))
        // A private neighbour's page sliding in with the bar swipe.
        assertTrue(PrivateLock.surfaceShowsPrivate(false, false, false, false, true))
        // The tab bar of a wide window lists the workspace's private tabs.
        assertTrue(PrivateLock.surfaceShowsPrivate(false, false, false, false, false, stripShown = true, stripListsPrivate = true))
        assertFalse(PrivateLock.surfaceShowsPrivate(false, false, false, false, false, stripShown = true, stripListsPrivate = false))
        assertFalse(PrivateLock.surfaceShowsPrivate(false, false, false, false, false, stripShown = false, stripListsPrivate = true))
    }

    @Test fun lockedPrivateTabsAreRedactedEverywhere() {
        assertTrue(PrivateLock.redact(locked = true, tabPrivate = true))
        assertFalse(PrivateLock.redact(locked = true, tabPrivate = false))
        assertFalse(PrivateLock.redact(locked = false, tabPrivate = true))
    }

    @Test fun privateTabUiClosesWhenThePrivateTabIsLeftOrLocks() {
        fun scope(id: Long, private: Boolean, locked: Boolean = false) = PrivateLock.Scope(id, private, locked)
        // Leaving a private tab: lock pane "Go to normal tabs" / Back / a link from another app / any switch.
        assertTrue(PrivateLock.dismissPrivateScoped(scope(1, true, locked = true), scope(2, false, locked = true)))
        assertTrue(PrivateLock.dismissPrivateScoped(scope(1, true), scope(2, false)))
        assertTrue(PrivateLock.dismissPrivateScoped(scope(1, true), scope(3, true)))
        // Private tabs lock while a private tab is active (its UI must not come back after the lock pane).
        assertTrue(PrivateLock.dismissPrivateScoped(scope(1, true), scope(1, true, locked = true)))
        // Nothing private is left behind: normal tab to anything, staying on the tab, unlocking, locking over a normal tab.
        assertFalse(PrivateLock.dismissPrivateScoped(scope(2, false), scope(1, true)))
        assertFalse(PrivateLock.dismissPrivateScoped(scope(2, false), scope(3, false)))
        assertFalse(PrivateLock.dismissPrivateScoped(scope(1, true), scope(1, true)))
        assertFalse(PrivateLock.dismissPrivateScoped(scope(1, true, locked = true), scope(1, true)))
        assertFalse(PrivateLock.dismissPrivateScoped(scope(2, false), scope(2, false, locked = true)))
    }
}

package com.voluene.monobrowser.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateNoticeTest {
    private val t0 = 1_000_000L

    @Test
    fun announcesAnUpdateStartedInTheApp() {
        assertTrue(UpdateNotice.shouldAnnounce("0.3.4", t0, t0 + 60_000, "0.3.4"))
        assertTrue(UpdateNotice.shouldAnnounce("v0.3.4", t0, t0 + 60_000, "0.3.5")) // already newer than the target
    }

    @Test
    fun staysQuietWithoutOurMarker() {
        assertFalse(UpdateNotice.shouldAnnounce(null, 0, t0, "0.3.4"))
        assertFalse(UpdateNotice.shouldAnnounce("", t0, t0, "0.3.4"))
    }

    @Test
    fun staleOrFutureMarkersAreIgnored() {
        assertFalse(UpdateNotice.shouldAnnounce("0.3.4", t0, t0 + UpdateNotice.MAX_AGE_MS + 1, "0.3.4"))
        assertTrue(UpdateNotice.shouldAnnounce("0.3.4", t0, t0 + UpdateNotice.MAX_AGE_MS, "0.3.4"))
        assertFalse(UpdateNotice.shouldAnnounce("0.3.4", t0 + 10, t0, "0.3.4")) // clock went back
    }

    @Test
    fun installedOlderThanTheTargetMeansTheInstallDidNotHappen() {
        assertFalse(UpdateNotice.shouldAnnounce("0.3.4", t0, t0 + 1, "0.3.3"))
        assertFalse(UpdateNotice.shouldAnnounce("0.3.4", t0, t0 + 1, "0.3.4-dev"))
        assertFalse(UpdateNotice.shouldAnnounce("garbage", t0, t0 + 1, "0.3.4"))
    }
}

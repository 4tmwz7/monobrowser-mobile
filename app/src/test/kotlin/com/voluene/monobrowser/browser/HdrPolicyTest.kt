package com.voluene.monobrowser.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrPolicyTest {
    private val playing = HdrPolicy.State(sdk = 34, displayHdr = true, enabled = true, fullScreen = true, pictureInPicture = false, resumed = true)

    @Test fun onlyFullScreenVideoOnAnHdrDisplayInFront() {
        assertTrue(HdrPolicy.wantHdr(playing))
        assertFalse(HdrPolicy.wantHdr(playing.copy(fullScreen = false))) // browsing UI stays SDR
        assertFalse(HdrPolicy.wantHdr(playing.copy(displayHdr = false))) // SDR panel / DeX monitor without HDR
        assertFalse(HdrPolicy.wantHdr(playing.copy(enabled = false))) // setting off
        assertFalse(HdrPolicy.wantHdr(playing.copy(pictureInPicture = true))) // the system composes PiP as SDR
        assertFalse(HdrPolicy.wantHdr(playing.copy(resumed = false))) // paused / going to background
        assertFalse(HdrPolicy.wantHdr(playing.copy(sdk = 25))) // no colour modes before Android 8.0
        assertTrue(HdrPolicy.wantHdr(playing.copy(sdk = 26)))
    }

    @Test fun displayCapability() {
        assertTrue(HdrPolicy.displaySupportsHdr(34, true, intArrayOf(2)))
        assertFalse(HdrPolicy.displaySupportsHdr(34, true, intArrayOf()))
        assertFalse(HdrPolicy.displaySupportsHdr(34, true, null))
        assertFalse(HdrPolicy.displaySupportsHdr(34, false, intArrayOf(1, 2)))
        assertFalse(HdrPolicy.displaySupportsHdr(25, true, intArrayOf(1)))
    }

    @Test fun noScreenCopiesFromOrRightAfterHdr() {
        val off = 10_000L
        assertTrue(HdrPolicy.skipScreenCopy(hdrOn = true, nowMs = 50_000L, hdrOffAtMs = 0L))
        assertTrue(HdrPolicy.skipScreenCopy(hdrOn = false, nowMs = off + 100, hdrOffAtMs = off))
        assertFalse(HdrPolicy.skipScreenCopy(hdrOn = false, nowMs = off + HdrPolicy.SETTLE_MS, hdrOffAtMs = off))
        // Never been in HDR.
        assertFalse(HdrPolicy.skipScreenCopy(hdrOn = false, nowMs = 5L, hdrOffAtMs = Long.MIN_VALUE / 2))
    }
}

package com.voluene.monobrowser.cost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabMeterTest {
    private fun report(
        doc: String = "a", t: Long, top: Int = 1, host: String = "example.com", hidden: Int = 0, end: Int = 0,
        k: Long = 0, e: Long = 0, n: Long = 0, lt: Long = 0, f: Long = 0, fr: Long = 0, v: Long = 0, a: Long = 0, iv: Int = 0,
    ) = PageReport(doc, t, top, host, hidden, end, k, e, n, lt, 0, f, fr, v, a, iv)

    @Test fun reportsAreCumulativeSoOnlyTheChangeCounts() {
        val m = TabMeter(isPrivate = false)
        val c1 = m.ingest(report(t = 5000, k = 1000, n = 3, lt = 200), 5_000, cellular = false, audible = false)!!
        assertEquals(1000, c1.delta.bytes)
        assertEquals(200, c1.delta.taskMs)
        assertEquals(5000, c1.delta.activeMs)
        assertEquals("example.com", c1.host)
        val c2 = m.ingest(report(t = 10_000, k = 1500, n = 4, lt = 200), 10_000, false, false)!!
        assertEquals(500, c2.delta.bytes)
        assertEquals(0, c2.delta.taskMs)
        assertEquals(5000, c2.delta.activeMs)
        assertEquals(1500, m.totals.bytes)
        assertEquals(10_000, m.totals.activeMs)
    }

    @Test fun estimatedBytesAreCountedAndFlagged() {
        val m = TabMeter(false)
        val c = m.ingest(report(t = 3000, k = 1000, e = 45_000), 3000, false, false)!!
        assertEquals(46_000, c.delta.bytes)
        assertEquals(45_000, c.delta.estBytes)
    }

    @Test fun cellularBytesAreMarked() {
        val m = TabMeter(false)
        val c = m.ingest(report(t = 3000, k = 1000), 3000, cellular = true, audible = false)!!
        assertEquals(1000, c.delta.cellBytes)
        assertEquals(0, m.ingest(report(t = 6000, k = 1000), 6000, true, false)!!.delta.cellBytes)
    }

    @Test fun aNewDocumentStartsFromZeroAndAnOldOnesLateReportIsNotCountedAgain() {
        val m = TabMeter(false)
        m.ingest(report("a", t = 5000, k = 1000), 5000, false, false)
        m.ingest(report("b", t = 2000, k = 300), 6000, false, false) // navigation: a new document
        // The old document's last report (pagehide) arrives after the new one began: only what is new in it counts.
        val late = m.ingest(report("a", t = 5500, k = 1100, end = 1), 6100, false, false)!!
        assertEquals(100, late.delta.bytes)
        assertEquals(1400, m.totals.bytes)
    }

    @Test fun aDocumentCannotFloodTheReceiver() {
        val m = TabMeter(false)
        assertNotNull(m.ingest(report(t = 5000, k = 10), 5000, false, false))
        assertNull(m.ingest(report(t = 5100, k = 20), 5100, false, false))
        assertNotNull(m.ingest(report(t = 6200, k = 30), 6200, false, false))
        // The last report of a page is never dropped.
        assertNotNull(m.ingest(report(t = 6300, k = 40, end = 1), 6300, false, false))
    }

    @Test fun framesAddToTheTabButNotToItsActiveTimeAndTheirHostIsThePages() {
        val m = TabMeter(false)
        m.ingest(report("top", t = 5000, k = 100, host = "page.com"), 5000, false, false)
        val frame = m.ingest(report("ad", t = 4000, top = 0, host = "", k = 5000), 5100, false, false)!!
        assertEquals(5000, frame.delta.bytes)
        assertEquals(0, frame.delta.activeMs)
        assertEquals("page.com", frame.host)
        assertEquals(5000, m.totals.activeMs)
    }

    @Test fun anAudibleTabWithoutMediaElementsIsCountedAsSound() {
        val m = TabMeter(false)
        val c = m.ingest(report(t = 5000), 5000, false, audible = true)!!
        assertEquals(5000, c.delta.audioMs)
        // A video the page reports itself is not counted twice as sound.
        val v = m.ingest(report(t = 10_000, v = 5000), 10_000, false, audible = true)!!
        assertEquals(0, v.delta.audioMs)
        assertEquals(5000, v.delta.videoMs)
    }

    @Test fun aLongGapIsNotCountedAsBusyTime() {
        val m = TabMeter(false)
        m.ingest(report(t = 5000), 5000, false, false)
        val c = m.ingest(report(t = 5000 + 30 * 60_000), 2_000_000, false, false)!!
        assertEquals(TabMeter.MAX_DT_MS, c.delta.activeMs)
    }

    @Test fun recentBusyShareFollowsWhatIsHappeningNow() {
        val m = TabMeter(false)
        var t = 0L
        var lt = 0L
        repeat(20) { // 20 x 5 s, the main thread busy 1 s of every 5 s
            t += 5000; lt += 1000
            m.ingest(report(t = t, lt = lt), t, false, false)
        }
        assertEquals(0.2, m.view(false).busyFraction, 0.02)
        repeat(30) { // then idle
            t += 5000
            m.ingest(report(t = t, lt = lt), t, false, false)
        }
        assertTrue(m.view(false).busyFraction < 0.02)
    }

    @Test fun hiddenStatisticsOnlyCoverHiddenTimeAndEndWhenShown() {
        val m = TabMeter(false)
        var t = 0L
        var fires = 0L
        repeat(8) { // hidden, 100 wake-ups every 5 s = 20 per second
            t += 5000; fires += 100
            m.ingest(report(t = t, hidden = 1, f = fires), t, false, false)
        }
        assertEquals(40_000, m.hiddenObservedMs)
        assertEquals(20.0, m.hiddenWakesPerSec, 0.01)
        assertEquals(0.01, m.hiddenBusy, 0.001) // 20 wake-ups of 0.5 ms each second = 1 % of the time
        t += 5000
        m.ingest(report(t = t, hidden = 0, f = fires), t, false, false)
        assertEquals(0, m.hiddenObservedMs)
        assertEquals(0.0, m.hiddenWakesPerSec, 0.0)
    }

    @Test fun releasedForgetsTheDocumentsButKeepsTheTotals() {
        val m = TabMeter(false)
        m.ingest(report(t = 5000, k = 1000), 5000, false, false)
        m.released()
        // The same document id again would count in full: documents of a released WebView never come back.
        m.ingest(report("n", t = 2000, k = 50), 9000, false, false)
        assertEquals(1050, m.totals.bytes)
    }

    @Test fun resetTotalsKeepsBaselinesSoNothingIsCountedTwice() {
        val m = TabMeter(false)
        m.ingest(report(t = 5000, k = 1000), 5000, false, false)
        m.resetTotals()
        assertTrue(m.totals.isEmpty)
        m.ingest(report(t = 10_000, k = 1200), 10_000, false, false)
        assertEquals(200, m.totals.bytes)
    }

    @Test fun mediaPlayingHoldsForAWhile() {
        val m = TabMeter(false)
        assertFalse(m.mediaPlaying(0))
        m.ingest(report(t = 5000, v = 4000), 5000, false, false)
        assertTrue(m.mediaPlaying(30_000))
        assertFalse(m.mediaPlaying(5000 + TabMeter.MEDIA_HOLD_MS + 1))
    }

    @Test fun intervalsAreTheLatestGaugeOfTheLiveDocuments() {
        val m = TabMeter(false)
        m.ingest(report("a", t = 5000, iv = 4), 5000, false, false)
        m.ingest(report("f", t = 5000, top = 0, iv = 2), 5100, false, false)
        assertEquals(6, m.view(false).intervals)
        m.ingest(report("f", t = 9000, top = 0, iv = 2, end = 1), 9000, false, false)
        assertEquals(4, m.view(false).intervals)
    }

    @Test fun theViewCarriesTheEstimate() {
        val m = TabMeter(false)
        m.ingest(report(t = 5000, k = 1_048_576, lt = 1000), 5000, false, false)
        val view = m.view(slowed = true)
        assertTrue(view.slowed)
        assertTrue(view.hasData)
        assertEquals(CostModel.energy(m.totals).total, view.totalMah, 1e-12)
    }

    @Test fun nativeBackgroundOverridesPageVisibilityFlag() {
        val m = TabMeter(false)
        var t = 0L
        var fires = 0L
        // Even if the page reports hidden = 0 (e.g. spoofed visibility), native background = true drives hidden stats.
        repeat(4) {
            t += 5000; fires += 100
            m.ingest(report(t = t, hidden = 0, f = fires), t, cellular = false, audible = false, background = true)
        }
        assertEquals(20_000, m.hiddenObservedMs)
        assertEquals(20.0, m.hiddenWakesPerSec, 0.01)
        // Switching back to foreground resets hidden tracking even if a stale report still has hidden = 1.
        t += 5000
        m.ingest(report(t = t, hidden = 1, f = fires), t, cellular = false, audible = false, background = false)
        assertEquals(0, m.hiddenObservedMs)
        assertEquals(0.0, m.hiddenWakesPerSec, 0.0)
    }
}

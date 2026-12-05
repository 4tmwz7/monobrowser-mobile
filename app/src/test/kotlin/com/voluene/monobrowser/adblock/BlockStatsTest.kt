package com.voluene.monobrowser.adblock

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneId
import java.time.ZonedDateTime

class BlockStatsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Europe/Warsaw")
    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0) = ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    // Unconfined: loads and flushes run inline; the 30 s debounce never fires (its delay does not elapse in a test).
    private fun stats(file: java.io.File, clock: () -> Long) = BlockStats(file, CoroutineScope(Dispatchers.Unconfined), clock) { zone }

    @Test fun everyTypeHasAnEstimate() {
        for (t in ResourceType.values()) assertTrue("$t", BlockSavings.bytesFor(t) > 0)
        assertTrue(BlockSavings.bytesFor(ResourceType.XHR) < BlockSavings.bytesFor(ResourceType.SCRIPT))
        assertTrue(BlockSavings.bytesFor(ResourceType.SCRIPT) < BlockSavings.bytesFor(ResourceType.MEDIA))
    }

    @Test fun timeIsAFixedPriceOfEachRequest() {
        assertEquals(0, BlockSavings.timeMs(0))
        assertEquals(50L * 1200, BlockSavings.timeMs(1200)) // 1 min
    }

    @Test fun countsTodayTotalAndBytes() {
        var now = at(2026, 3, 10)
        val s = stats(tmp.newFile("a.json"), { now })
        s.record(ResourceType.SCRIPT)
        s.record(ResourceType.XHR)
        s.record(ResourceType.XHR)
        val snap = s.snapshot()
        assertEquals(3, snap.today)
        assertEquals(3, snap.total)
        assertEquals(BlockSavings.bytesFor(ResourceType.SCRIPT) + 2 * BlockSavings.bytesFor(ResourceType.XHR), snap.bytesToday)
        assertEquals(snap.bytesToday, snap.bytesTotal)
        assertEquals("2026-03-10", snap.day)
        assertEquals(3 * 50L, snap.timeTodayMs)
    }

    @Test fun todayResetsAtLocalMidnightTotalStays() {
        var now = at(2026, 3, 10, 23, 59)
        val s = stats(tmp.newFile("b.json"), { now })
        s.record(ResourceType.IMAGE)
        s.record(ResourceType.IMAGE)
        now = at(2026, 3, 11, 0, 0)
        assertEquals(0, s.snapshot().today) // seen by the reader before any new request
        s.record(ResourceType.IMAGE)
        val snap = s.snapshot()
        assertEquals(1, snap.today)
        assertEquals(3, snap.total)
        assertEquals(BlockSavings.bytesFor(ResourceType.IMAGE), snap.bytesToday)
        assertEquals(3 * BlockSavings.bytesFor(ResourceType.IMAGE), snap.bytesTotal)
        assertEquals("2026-03-11", snap.day)
    }

    @Test fun savedCountsSurviveARestartAndOldDaysOnlyKeepTheirTotal() {
        val file = tmp.newFile("c.json")
        var now = at(2026, 3, 10)
        val first = stats(file, { now })
        first.record(ResourceType.SCRIPT)
        first.record(ResourceType.SCRIPT)
        first.flush()
        assertTrue(file.length() > 0)

        // Same day: everything comes back.
        val sameDay = stats(file, { now + 3_600_000 }).snapshot()
        assertEquals(2, sameDay.today)
        assertEquals(2, sameDay.total)

        // Next day: today starts at 0, the total stays.
        val nextDay = stats(file, { at(2026, 3, 11) }).snapshot()
        assertEquals(0, nextDay.today)
        assertEquals(0, nextDay.bytesToday)
        assertEquals(2, nextDay.total)
        assertEquals(2 * BlockSavings.bytesFor(ResourceType.SCRIPT), nextDay.bytesTotal)
    }

    @Test fun requestsCountedBeforeTheFileIsReadAreKept() {
        val file = tmp.newFile("d.json")
        val now = at(2026, 3, 10)
        stats(file, { now }).apply { record(ResourceType.OTHER); flush() }
        // A new process counts a request first (the file is still being read), then the stored numbers are added.
        val late = BlockStats(file, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined), { now }) { zone }
        late.record(ResourceType.OTHER)
        assertEquals(2, late.snapshot().total)
    }

    @Test fun corruptOrMissingFileStartsFromZero() {
        val file = tmp.newFile("e.json").also { it.writeText("{oops") }
        assertEquals(0, stats(file, { at(2026, 3, 10) }).snapshot().total)
        assertEquals(0, stats(java.io.File(tmp.root, "missing.json"), { at(2026, 3, 10) }).snapshot().total)
    }

    @Test fun resetZeroesEverythingAndPersistsIt() {
        val file = tmp.newFile("f.json")
        val now = at(2026, 3, 10)
        val s = stats(file, { now })
        s.record(ResourceType.SCRIPT)
        s.reset()
        assertEquals(0, s.snapshot().total)
        assertEquals(0, stats(file, { now }).snapshot().total)
    }

    @Test fun midnightMathFollowsTheZone() {
        // Clock change: the day of 2026-03-29 in Warsaw has 23 hours.
        val start = BlockDays.startOfDay(at(2026, 3, 29, 12), zone)
        val next = BlockDays.nextMidnight(at(2026, 3, 29, 12), zone)
        assertEquals(23 * 3_600_000L, next - start)
        assertEquals(at(2026, 3, 29, 0), start)
        assertEquals("2026-03-29", BlockDays.key(at(2026, 3, 29, 0, 30), zone))
        assertEquals("2026-03-28", BlockDays.key(start - 1, zone))
    }

    @Test fun snapshotOnDayKeepsTotalsOnly() {
        val s = BlockSnapshot("2026-03-10", 5, 50, 500, 5000)
        assertEquals(s, s.onDay("2026-03-10"))
        assertEquals(BlockSnapshot("2026-03-11", 0, 50, 0, 5000), s.onDay("2026-03-11"))
    }

    // A scope whose launches wait until the test lets them run: the initial load and the debounced save are delayed.
    private fun delayed(file: java.io.File, clock: () -> Long): Pair<BlockStats, kotlinx.coroutines.test.TestScope> {
        val scope = kotlinx.coroutines.test.TestScope(kotlinx.coroutines.test.StandardTestDispatcher())
        return BlockStats(file, scope, clock) { zone } to scope
    }

    @Test fun anInitialLoadThatArrivesLateIsMerged() {
        val file = tmp.newFile("g.json")
        val now = at(2026, 3, 10)
        stats(file, { now }).apply { record(ResourceType.SCRIPT); flush() }
        val (late, scope) = delayed(file) { now }
        late.record(ResourceType.SCRIPT) // counted before the file was read
        assertEquals(1, late.snapshot().total)
        scope.testScheduler.runCurrent()
        assertEquals(2, late.snapshot().total)
        assertEquals(2, late.snapshot().today)
    }

    @Test fun resetBeforeTheInitialLoadIsNotUndoneByIt() {
        val file = tmp.newFile("h.json")
        val now = at(2026, 3, 10)
        stats(file, { now }).apply { record(ResourceType.SCRIPT); record(ResourceType.SCRIPT); flush() }
        val (late, scope) = delayed(file) { now }
        late.reset()
        scope.testScheduler.advanceUntilIdle() // the load runs after the reset, then the reset's save
        assertEquals(0, late.snapshot().total)
        assertEquals(0, late.snapshot().today)
        assertEquals(0, stats(file, { now }).snapshot().total) // and the file says so too
    }

    @Test fun awaitLoadedCompletesAlsoForAMissingFile() {
        val (s, scope) = delayed(java.io.File(tmp.root, "none.json")) { at(2026, 3, 10) }
        var ready = false
        scope.launch { s.awaitLoaded(); ready = true }
        scope.testScheduler.runCurrent()
        assertTrue(ready)
    }

    @Test fun aFreshProcessWithNothingBlockedWritesNothing() {
        val file = java.io.File(tmp.root, "fresh.json")
        val s = stats(file, { at(2026, 3, 10) })
        s.snapshot() // rolls the first day over
        s.flush()
        assertFalse(file.exists())
    }

    @Test fun aNewDayMakesTheFileStaleAndOnlyThenIsItRewritten() {
        val file = tmp.newFile("i.json")
        var now = at(2026, 3, 10)
        val s = stats(file, { now })
        s.record(ResourceType.SCRIPT)
        s.flush()
        val before = file.readText()
        s.flush() // nothing changed: skipped
        assertEquals(before, file.readText())
        now = at(2026, 3, 11)
        assertEquals(0, s.snapshot().today)
        s.flush() // the day changed: today's zero is saved
        assertTrue(file.readText().contains("2026-03-11"))
    }

    @Test fun theDebouncedSaveWritesOnceAfterThirtySeconds() {
        val file = java.io.File(tmp.root, "j.json")
        val (s, scope) = delayed(file) { at(2026, 3, 10) }
        scope.testScheduler.runCurrent() // initial load
        repeat(5) { s.record(ResourceType.SCRIPT) }
        scope.testScheduler.advanceTimeBy(BlockStats.SAVE_DELAY_MS - 1)
        scope.testScheduler.runCurrent()
        assertFalse(file.exists())
        scope.testScheduler.advanceTimeBy(2)
        scope.testScheduler.runCurrent()
        assertTrue(file.readText().contains("\"total\":5"))
    }
}

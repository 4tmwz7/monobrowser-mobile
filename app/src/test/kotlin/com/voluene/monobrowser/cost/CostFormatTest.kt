package com.voluene.monobrowser.cost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CostFormatTest {
    private val en = Locale.US
    private val pl = Locale("pl", "PL")

    @Test fun bytes() {
        assertEquals("0 B", CostFormat.bytes(0, en))
        assertEquals("812 B", CostFormat.bytes(812, en))
        assertEquals("1.5 kB", CostFormat.bytes(1536, en))
        assertEquals("3.2 MB", CostFormat.bytes((3.2 * 1024 * 1024).toLong(), en))
        assertEquals("120 MB", CostFormat.bytes(120L * 1024 * 1024, en))
        assertEquals("1.2 GB", CostFormat.bytes((1.2 * 1024 * 1024 * 1024).toLong(), en))
        assertEquals("0 B", CostFormat.bytes(-5, en))
    }

    @Test fun numbersFollowTheLocale() {
        assertEquals("3,2 MB", CostFormat.bytes((3.2 * 1024 * 1024).toLong(), pl))
        assertEquals("1,2%", CostFormat.battery(1.2, pl))
        assertEquals("1.2%", CostFormat.battery(1.2, en))
    }

    @Test fun batteryPercent() {
        assertEquals("0%", CostFormat.battery(0.0, en))
        assertEquals("<0.1%", CostFormat.battery(0.03, en))
        assertEquals("<0,1%", CostFormat.battery(0.03, pl))
        assertEquals("0.4%", CostFormat.battery(0.4, en))
        assertEquals("4.2%", CostFormat.battery(4.2, en))
        assertEquals("12%", CostFormat.battery(12.3, en))
    }

    @Test fun shareOfTime() {
        assertEquals("0%", CostFormat.share(0.0, en))
        assertEquals("<1%", CostFormat.share(0.004, en))
        assertEquals("12%", CostFormat.share(0.12, en))
        assertEquals("100%", CostFormat.share(7.0, en))
    }

    @Test fun cpuTime() {
        assertEquals("850 ms", CostFormat.cpuTime(850.0, en))
        assertEquals("4.5 s", CostFormat.cpuTime(4500.0, en))
        assertEquals("12 s", CostFormat.cpuTime(12_000.0, en))
        assertEquals("4.5 min", CostFormat.cpuTime(270_000.0, en))
        assertEquals("1.5 h", CostFormat.cpuTime(5_400_000.0, en))
        assertEquals("4,5 s", CostFormat.cpuTime(4500.0, pl))
    }

    @Test fun dataIsMarkedWhenPartlyGuessed() {
        assertEquals("1 kB", CostFormat.data(1024, 0, en))
        assertEquals("≈ 1 kB", CostFormat.data(1024, 100, en))
    }

    @Test fun tabLine() {
        val view = TabCostView(
            CostCounters(bytes = 3L * 1024 * 1024, taskMs = 1000), CostModel.Energy(40.0, 0.0, 0.0), 0.1, 10.0, 0, false,
        )
        assertEquals("≈ 1% · 3 MB", CostFormat.tabLine(view, 4000.0, en))
    }

    @Test fun barFraction() {
        assertEquals(0f, CostFormat.barFraction(0.0, 5.0), 0f)
        assertEquals(1f, CostFormat.barFraction(5.0, 5.0), 0f)
        assertEquals(0.5f, CostFormat.barFraction(2.5, 5.0), 1e-6f)
        assertTrue(CostFormat.barFraction(0.00001, 5.0) >= 0.04f) // any cost leaves a visible sliver
        assertEquals(0f, CostFormat.barFraction(1.0, 0.0), 0f)
    }
}

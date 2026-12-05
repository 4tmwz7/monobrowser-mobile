package com.voluene.monobrowser.ui.start

import com.voluene.monobrowser.ui.start.RoughDuration.Unit
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class StatsFormatTest {
    @Test fun countsGroupDigitsByLocale() {
        assertEquals("15,402", StatsFormat.count(15_402, Locale.US))
        assertEquals("0", StatsFormat.count(0, Locale.US))
        // Polish uses a (non-breaking) space, German a dot.
        assertEquals("15.402", StatsFormat.count(15_402, Locale.GERMANY))
        assertEquals(15402L, StatsFormat.count(15_402, Locale("pl", "PL")).filter { it.isDigit() }.toLong())
    }

    @Test fun durationsRoundToMinutesThenHours() {
        assertEquals(RoughDuration(0.0, Unit.UNDER_MINUTE), StatsFormat.roughDuration(0))
        assertEquals(RoughDuration(0.0, Unit.UNDER_MINUTE), StatsFormat.roughDuration(59_999))
        assertEquals(RoughDuration(1.0, Unit.MINUTES), StatsFormat.roughDuration(60_000))
        assertEquals(RoughDuration(21.0, Unit.MINUTES), StatsFormat.roughDuration(21 * 60_000L + 20_000))
        assertEquals(RoughDuration(59.0, Unit.MINUTES), StatsFormat.roughDuration(59 * 60_000L + 40_000)) // never "60 min"
        assertEquals(RoughDuration(1.0, Unit.HOURS), StatsFormat.roughDuration(60 * 60_000L))
        assertEquals(RoughDuration(2.5, Unit.HOURS), StatsFormat.roughDuration(150 * 60_000L))
        assertEquals(RoughDuration(12.0, Unit.HOURS), StatsFormat.roughDuration(12 * 3_600_000L + 20 * 60_000L))
        assertEquals(RoughDuration(0.0, Unit.UNDER_MINUTE), StatsFormat.roughDuration(-5))
    }

    @Test fun durationNumbersUseTheLocalesDecimalSign() {
        assertEquals("2.5", StatsFormat.durationNumber(RoughDuration(2.5, Unit.HOURS), Locale.US))
        assertEquals("2,5", StatsFormat.durationNumber(RoughDuration(2.5, Unit.HOURS), Locale.GERMANY))
        assertEquals("3", StatsFormat.durationNumber(RoughDuration(3.0, Unit.HOURS), Locale.US))
        assertEquals("21", StatsFormat.durationNumber(RoughDuration(21.0, Unit.MINUTES), Locale.US))
    }
}

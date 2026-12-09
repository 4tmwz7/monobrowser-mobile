package com.voluene.monobrowser.cost

import java.text.NumberFormat
import java.util.Locale

/** Numbers of the cost screens, formatted for the locale (pure; the locale is passed in). Units are the same in every language. */
object CostFormat {
    private const val KB = 1024.0

    /** "812 B", "3.2 kB", "48 MB", "1.2 GB": three significant digits at most, the locale's decimal mark. */
    fun bytes(n: Long, locale: Locale): String {
        val b = n.coerceAtLeast(0).toDouble()
        val (value, unit) = when {
            b < KB -> b to "B"
            b < KB * KB -> b / KB to "kB"
            b < KB * KB * KB -> b / (KB * KB) to "MB"
            else -> b / (KB * KB * KB) to "GB"
        }
        val format = NumberFormat.getNumberInstance(locale)
        format.maximumFractionDigits = if (unit == "B" || value >= 100) 0 else 1
        format.minimumFractionDigits = 0
        return "${format.format(value)} $unit"
    }

    /** A battery percentage: "< 0.1 %" for next to nothing, one decimal below 10 %, whole above. */
    fun battery(percent: Double, locale: Locale): String {
        val p = percent.coerceAtLeast(0.0)
        if (p == 0.0) return NumberFormat.getIntegerInstance(locale).format(0) + "%"
        if (p < 0.05) return "<" + NumberFormat.getNumberInstance(locale).apply { minimumFractionDigits = 1; maximumFractionDigits = 1 }.format(0.1) + "%"
        val format = NumberFormat.getNumberInstance(locale)
        format.maximumFractionDigits = if (p < 10) 1 else 0
        format.minimumFractionDigits = 0
        return format.format(p) + "%"
    }

    /** A share of time ("12%"), whole percent; "<1%" for a trace. */
    fun share(fraction: Double, locale: Locale): String {
        val p = fraction.coerceIn(0.0, 1.0) * 100
        if (p > 0.0 && p < 1.0) return "<" + NumberFormat.getIntegerInstance(locale).format(1) + "%"
        return NumberFormat.getIntegerInstance(locale).format(Math.round(p)) + "%"
    }

    /** CPU time: "850 ms", "12 s", "4.5 min", "1.3 h". */
    fun cpuTime(ms: Double, locale: Locale): String {
        val format = NumberFormat.getNumberInstance(locale)
        format.minimumFractionDigits = 0
        return when {
            ms < 1000 -> { format.maximumFractionDigits = 0; "${format.format(ms)} ms" }
            ms < 60_000 -> { format.maximumFractionDigits = if (ms < 10_000) 1 else 0; "${format.format(ms / 1000)} s" }
            ms < 3_600_000 -> { format.maximumFractionDigits = 1; "${format.format(ms / 60_000)} min" }
            else -> { format.maximumFractionDigits = 1; "${format.format(ms / 3_600_000)} h" }
        }
    }

    /** The data figure with a leading "≈" when part of it is a guess ([estBytes] > 0). */
    fun data(bytes: Long, estBytes: Long, locale: Locale): String = (if (estBytes > 0) "≈ " else "") + bytes(bytes, locale)

    /** The short label of a tab card: "≈ 1.2% · 8.4 MB". */
    fun tabLine(view: TabCostView, capacityMah: Double, locale: Locale): String =
        "≈ " + battery(CostModel.batteryPercent(view.totalMah, capacityMah), locale) + " · " + data(view.totals.bytes, view.totals.estBytes, locale)

    /** The tab card's bar: this tab's share of the most expensive tab shown (0..1; at least a sliver for any cost). */
    fun barFraction(mah: Double, maxMah: Double): Float =
        if (maxMah <= 0.0 || mah <= 0.0) 0f else (mah / maxMah).toFloat().coerceIn(0.04f, 1f)
}

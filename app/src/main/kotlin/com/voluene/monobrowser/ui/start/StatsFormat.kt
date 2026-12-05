package com.voluene.monobrowser.ui.start

import java.text.NumberFormat
import java.util.Locale

/** A rounded duration for the statistics: [value] in [unit] (the text of the unit comes from the string resources). */
data class RoughDuration(val value: Double, val unit: Unit) {
    enum class Unit { UNDER_MINUTE, MINUTES, HOURS }
}

/** Number and duration formatting of the start page's statistics (pure; the locale is passed in). */
object StatsFormat {
    /** A whole number with the locale's digit grouping ("15 402", "15,402"). */
    fun count(n: Long, locale: Locale): String = NumberFormat.getIntegerInstance(locale).format(n)

    /** Less than a minute, whole minutes below an hour, then hours (one decimal below 10 h, whole above). */
    fun roughDuration(ms: Long): RoughDuration {
        val minutes = ms.coerceAtLeast(0) / 60_000.0
        return when {
            minutes < 1 -> RoughDuration(0.0, RoughDuration.Unit.UNDER_MINUTE)
            minutes < 60 -> RoughDuration(Math.round(minutes).toDouble().coerceAtMost(59.0), RoughDuration.Unit.MINUTES)
            else -> {
                val hours = minutes / 60
                RoughDuration(if (hours < 10) Math.round(hours * 10) / 10.0 else Math.round(hours).toDouble(), RoughDuration.Unit.HOURS)
            }
        }
    }

    /** The number of a [RoughDuration] in the locale (no decimals when whole: "3", "2.5"). */
    fun durationNumber(d: RoughDuration, locale: Locale): String {
        val format = NumberFormat.getNumberInstance(locale)
        format.maximumFractionDigits = if (d.unit == RoughDuration.Unit.HOURS) 1 else 0
        return format.format(d.value)
    }
}

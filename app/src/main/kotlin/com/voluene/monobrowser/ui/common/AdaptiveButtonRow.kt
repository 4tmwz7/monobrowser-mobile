package com.voluene.monobrowser.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Buttons that never break a word: all on one row when every label fits on one line there (the spare width is shared
 * equally); else the first button on a row of its own and the rest on the row below; else one button per row. The
 * buttons of a row always get the same height, so large system fonts or display sizes never give a ragged row.
 */
@Composable
fun AdaptiveButtonRow(modifier: Modifier = Modifier, spacing: Dp = 8.dp, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val natural = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth
        else constraints.constrainWidth(natural.sum() + gap * (natural.size - 1).coerceAtLeast(0))
        fun fits(items: List<Int>) = items.sumOf { natural[it] } + gap * (items.size - 1) <= maxWidth
        val all = measurables.indices.toList()
        val lines: List<List<Int>> = when {
            all.isEmpty() -> emptyList()
            fits(all) -> listOf(all)
            all.size > 2 && fits(all.drop(1)) -> listOf(listOf(all.first()), all.drop(1))
            else -> all.map { listOf(it) }
        }
        // Width of each button: its natural width plus an equal share of what is left (the last takes the rounding).
        val widths = IntArray(measurables.size)
        for (line in lines) {
            val spare = (maxWidth - line.sumOf { natural[it] } - gap * (line.size - 1)).coerceAtLeast(0)
            var used = 0
            line.forEachIndexed { i, index ->
                val share = if (i == line.lastIndex) spare - used else spare / line.size
                used += share
                widths[index] = (natural[index] + share).coerceAtMost(maxWidth)
            }
        }
        val lineHeights = lines.map { line -> line.maxOf { measurables[it].minIntrinsicHeight(widths[it]) } }
        val placeables = arrayOfNulls<androidx.compose.ui.layout.Placeable>(measurables.size)
        lines.forEachIndexed { l, line ->
            for (index in line) placeables[index] = measurables[index].measure(Constraints.fixed(widths[index], lineHeights[l]))
        }
        val height = (lineHeights.sum() + gap * (lines.size - 1).coerceAtLeast(0)).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(maxWidth, height) {
            var y = 0
            lines.forEachIndexed { l, line ->
                var x = 0
                for (index in line) {
                    placeables[index]!!.placeRelative(x, y)
                    x += widths[index] + gap
                }
                y += lineHeights[l] + gap
            }
        }
    }
}

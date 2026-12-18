package com.voluene.monobrowser.ui.common

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.accent
import kotlin.math.roundToInt

/**
 * A 0..100 slider: a hairline track with a hard bar as the thumb (MONO) or a round thumb on a soft track (MATERIAL).
 * [onChange] follows the finger; [onChangeFinished] comes once when it lets go (the place to store the value).
 */
@Composable
fun MonoSlider(
    value: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onChangeFinished: () -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val change by rememberUpdatedState(onChange)
    val finished by rememberUpdatedState(onChangeFinished)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val fill = accent.fill
    val ink = scheme.onBackground
    val material = tokens.isMaterial
    val thumbHalf = 12.dp
    Box(
        modifier.fillMaxWidth().height(40.dp)
            .then(if (enabled) Modifier else Modifier.alpha(0.4f))
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), 0f..100f, steps = 99)
                if (enabled) setProgress { target -> change(target.roundToInt().coerceIn(0, 100)); finished(); true }
            }
            .pointerInput(enabled, rtl) {
                if (!enabled) return@pointerInput
                val inset = thumbHalf.toPx()
                fun at(x: Float): Int {
                    val f = ((x - inset) / (size.width - 2 * inset).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    return ((if (rtl) 1f - f else f) * 100f).roundToInt()
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Only a sideways move (or a tap) is the slider's: a vertical one stays the page's scroll.
                    val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() }
                    if (slop == null) {
                        // A tap (lifted without moving, nobody took it) puts the thumb there; a scroll leaves it be.
                        val up = currentEvent.changes.firstOrNull { it.id == down.id }
                        if (up != null && !up.pressed && !up.isConsumed) {
                            up.consume()
                            change(at(up.position.x))
                            finished()
                        }
                        return@awaitEachGesture
                    }
                    change(at(slop.position.x))
                    try {
                        horizontalDrag(slop.id) { c ->
                            c.consume()
                            change(at(c.position.x))
                        }
                    } finally {
                        finished() // also when the gesture is taken away: the shown value is then stored, not lost
                    }
                }
            }
            .drawBehind {
                val inset = thumbHalf.toPx()
                val width = size.width - 2 * inset
                val f = value.coerceIn(0, 100) / 100f
                val x = inset + width * (if (rtl) 1f - f else f)
                val cy = size.height / 2
                if (material) {
                    val track = 6.dp.toPx()
                    val r = CornerRadius(track / 2, track / 2)
                    drawRoundRect(ink.copy(alpha = 0.16f), Offset(inset, cy - track / 2), Size(width, track), r)
                    val from = if (rtl) x else inset
                    drawRoundRect(fill, Offset(from, cy - track / 2), Size(if (rtl) inset + width - x else x - inset, track), r)
                    drawCircle(fill, 10.dp.toPx(), Offset(x, cy))
                } else {
                    val line = 2.dp.toPx()
                    drawRect(ink.copy(alpha = 0.3f), Offset(inset, cy - line / 2), Size(width, line))
                    val from = if (rtl) x else inset
                    drawRect(ink, Offset(from, cy - line / 2), Size(if (rtl) inset + width - x else x - inset, line))
                    val bar = 6.dp.toPx()
                    val h = 24.dp.toPx()
                    drawRect(fill, Offset(x - bar / 2, cy - h / 2), Size(bar, h))
                }
            },
    )
}

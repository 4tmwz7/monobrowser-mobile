package com.voluene.monobrowser.ui.common

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.UiMotion
import kotlinx.coroutines.flow.collectLatest

/*
 * Small motion building blocks. The rule of the app: something moves only when it changes its place or state, for about
 * 200 ms, and never in the way of a tap. Every spec comes from [Motion] / [UiMotion]. Compose itself makes all of them
 * instant when the system's animations are off.
 */

/**
 * A row of a list glides to its new place when another one goes, comes or is reordered. Not [enabled] while a list is
 * being typed into or loads (results must be there at once). Without [fadeOut] a removed row is gone at once: for rows
 * that were swiped away and are off screen already.
 */
@Composable
fun LazyItemScope.motionItem(enabled: Boolean = true, fadeOut: Boolean = true): Modifier {
    val motion = LocalUiTokens.current.motion
    // Snap instead of no spec: a list only keeps track of rows that have one, and an untracked row would fly in from the
    // edge of the screen the moment its motion is switched on.
    return Modifier.animateItem(
        fadeInSpec = if (enabled) tween(Motion.FADE_IN_MS, easing = Motion.Standard) else snap(),
        placementSpec = if (enabled) motion.moveSpring else snap(),
        fadeOutSpec = if (enabled && fadeOut) tween(Motion.FADE_OUT_MS, easing = Motion.Standard) else null,
    )
}

/** Rows that depend on another setting: they unfold under it and fold back. Nothing moves when the page opens. */
@Composable
fun Reveal(visible: Boolean, content: @Composable () -> Unit) {
    val motion = LocalUiTokens.current.motion
    AnimatedVisibility(
        visible,
        enter = expandVertically(motion.sizeSpring, expandFrom = Alignment.Top) + fadeIn(tween(Motion.FADE_IN_MS, easing = Motion.Standard)),
        exit = shrinkVertically(motion.sizeSpring, shrinkTowards = Alignment.Top) + fadeOut(tween(Motion.FADE_OUT_MS, easing = Motion.Standard)),
    ) { Column(Modifier.fillMaxWidth()) { content() } }
}

/** One level of a hierarchy replaces another: deeper ([forward]) comes from the end, back up from the start. */
fun levelTransition(forward: Boolean, motion: UiMotion): ContentTransform {
    val sign = if (forward) 1 else -1
    return ContentTransform(
        targetContentEnter = slideInHorizontally(motion.moveSpring) { it * sign / 10 } + fadeIn(tween(Motion.FADE_IN_MS, delayMillis = 40, easing = Motion.Standard)),
        initialContentExit = slideOutHorizontally(motion.exitTween(Motion.FADE_OUT_MS)) { -it * sign / 14 } + fadeOut(tween(Motion.LEVEL_OUT_MS, easing = Motion.Standard)),
        sizeTransform = null,
    )
}

// ---- counter ----

/** The count a picture of the counter already shows (a swipe to a new tab): the real one then takes it over without rolling. */
class PicturedCount {
    private var count = -1
    private var until = 0L

    fun show(value: Int) { count = value; until = Long.MAX_VALUE }
    fun gone() { if (until == Long.MAX_VALUE) until = SystemClock.uptimeMillis() + HANDOVER_MS }
    fun covers(value: Int): Boolean = value == count && SystemClock.uptimeMillis() <= until

    private companion object { const val HANDOVER_MS = 400L }
}

/** A number that rolls when it changes: up from below when it grows, down from above when it shrinks. */
@Composable
fun RollingCount(value: Int, pictured: PicturedCount, content: @Composable (Int) -> Unit) {
    AnimatedContent(
        targetState = value,
        contentAlignment = Alignment.Center,
        transitionSpec = {
            if (pictured.covers(targetState)) {
                fadeIn(snap()) togetherWith fadeOut(snap()) using null
            } else {
                val sign = if (targetState > initialState) 1 else -1
                (slideInVertically(Motion.enterTween(Motion.COUNT_IN_MS)) { it * sign / 2 } + fadeIn(tween(Motion.COUNT_IN_MS, easing = Motion.Standard))) togetherWith
                    (slideOutVertically(Motion.exitTween(Motion.COUNT_OUT_MS)) { -it * sign / 2 } + fadeOut(tween(Motion.COUNT_OUT_MS, easing = Motion.Standard))) using
                    SizeTransform(clip = false) { _, _ -> snap() }
            }
        },
        label = "count",
    ) { shown -> content(shown) }
}

// ---- load line ----

/**
 * The thin load-progress line: glides between the steps the page reports, runs to the end when the page is done and
 * fades. Another [tabId] shows its own state at once. Only the draw phase of this line runs per frame.
 */
@Composable
fun LoadLine(tabId: Long, loading: Boolean, progress: () -> Int, color: Color, modifier: Modifier = Modifier) {
    val current by rememberUpdatedState(progress)
    fun reported() = (current() / 100f).coerceIn(0f, 1f)
    val fraction = remember(tabId) { Animatable(if (loading) reported() else 0f) }
    val alpha = remember(tabId) { Animatable(if (loading) 1f else 0f) }
    LaunchedEffect(tabId, loading) {
        if (loading) {
            fraction.snapTo(reported())
            alpha.snapTo(1f)
            snapshotFlow { reported() }.collectLatest { target ->
                // A redirect starts over: the line never runs backwards.
                if (target < fraction.value) fraction.snapTo(target)
                else fraction.animateTo(target, tween(Motion.LOAD_STEP_MS, easing = Motion.Standard))
            }
        } else if (alpha.value > 0f) {
            fraction.animateTo(1f, tween(Motion.LOAD_END_MS, easing = Motion.Standard))
            alpha.animateTo(0f, tween(Motion.LOAD_FADE_MS, easing = Motion.Standard))
        }
    }
    Box(
        modifier.fillMaxWidth().height(2.dp).drawBehind {
            val a = alpha.value
            if (a > 0f) drawRect(color, size = Size(size.width * fraction.value, size.height), alpha = a)
        },
    )
}

// ---- sliding selection ----

/**
 * The fill of the selected chip of a row, which slides to the next one. Chips report their place ([selectionChip]), the
 * row draws the fill ([slidingSelection]); a chip that only moves or changes its width takes its fill along at once.
 */
@Stable
class SlidingSelection internal constructor(initial: Any) {
    internal val bounds = mutableStateMapOf<Any, Rect>()
    private var target by mutableStateOf(initial)
    private var from: Rect? = null
    private val travel = Animatable(1f)

    internal fun fill(): Rect? {
        val to = bounds[target] ?: return null
        val start = from
        val t = travel.value
        return if (start == null || t == 1f) to else lerp(start, to, t)
    }

    internal suspend fun select(key: Any, spec: FiniteAnimationSpec<Float>) {
        if (key == target) return
        from = fill()
        target = key
        travel.snapTo(0f)
        travel.animateTo(1f, spec)
    }
}

@Composable
fun rememberSlidingSelection(selected: Any): SlidingSelection {
    val spec = LocalUiTokens.current.motion.selectSpring
    val selection = remember { SlidingSelection(selected) }
    LaunchedEffect(selected) { selection.select(selected, spec) }
    return selection
}

/** Reports the place of the chip [key]; first in the chip's chain, directly in the row that has [slidingSelection] last in its own. */
@Composable
fun Modifier.selectionChip(selection: SlidingSelection, key: Any): Modifier {
    DisposableEffect(selection, key) { onDispose { selection.bounds.remove(key) } }
    return onPlaced {
        val place = Rect(it.positionInParent(), it.size.toSize())
        if (selection.bounds[key] != place) selection.bounds[key] = place
    }
}

/**
 * Draws the chips: background ([base]), content, and over the selected one the [fill] with the content in [onFill], then
 * the [border]s. The content turns exactly where the fill covers it, so it stays readable while the fill moves. Chips
 * draw their content in the unselected colour only.
 */
@Composable
fun Modifier.slidingSelection(selection: SlidingSelection, shape: Shape, base: Color, fill: Color, onFill: Color, border: Color): Modifier {
    val inverted = rememberGraphicsLayer()
    return drawWithContent {
        val places = selection.bounds.values.toList()
        places.forEach { drawChip(it, shape, base) }
        drawContent()
        selection.fill()?.let { place ->
            inverted.colorFilter = ColorFilter.tint(onFill)
            inverted.record { this@drawWithContent.drawContent() }
            val area = Path().apply { addOutline(shape.createOutline(place.size, layoutDirection, this@drawWithContent)); translate(place.topLeft) }
            clipPath(area) {
                drawRect(fill)
                drawLayer(inverted)
            }
        }
        val line = 1.dp.toPx()
        places.forEach { drawChip(it.deflate(line / 2), shape, border, Stroke(line)) }
    }
}

private fun DrawScope.drawChip(place: Rect, shape: Shape, color: Color, style: DrawStyle = Fill) =
    translate(place.left, place.top) { drawOutline(shape.createOutline(place.size, layoutDirection, this), color, style = style) }

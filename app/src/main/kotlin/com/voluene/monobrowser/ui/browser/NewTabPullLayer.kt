package com.voluene.monobrowser.ui.browser

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The "new tab" pull: the start page of a tab that does not exist yet rises with the finger ([progress] 0..1 of the
 * screen). The real tab is created only on commit ([onCommit], after the sheet has come all the way in); until then
 * nothing changes in the tab list. Reading [progress] in the layer phase keeps a drag from recomposing anything.
 */
@Stable
class NewTabPullState(private val scope: CoroutineScope) {
    var progress by mutableFloatStateOf(0f)
        private set

    /** The sheet is composed (while it is pulled, springs back or waits for the new tab to appear). */
    var shown by mutableStateOf(false)
        private set

    private var active = false
    private var job: Job? = null

    /** The bar's end of the pull; [distance] is the full travel (px), [onCommit] creates the tab and waits for it to show. */
    fun target(distance: () -> Float, onCommit: suspend () -> Unit): TabsPull = TabsPull(
        onDrag = { p ->
            if (!active && p > 0f) {
                job?.cancel()
                job = null
                active = true
                shown = true
            }
            if (active) progress = p.coerceIn(0f, 1f)
        },
        onRelease = { open, velocity ->
            if (active) {
                active = false
                job = scope.launch {
                    try {
                        val spec = spring<Float>(dampingRatio = 1f, stiffness = 500f)
                        animate(progress, if (open) 1f else 0f, velocity / distance().coerceAtLeast(1f), spec) { v, _ -> progress = v }
                        if (open) onCommit()
                    } finally {
                        // A cancelled settle leaves the state to whoever cancelled it (reset, or a new pull).
                        if (isActive) {
                            shown = false
                            progress = 0f
                        }
                    }
                }
            }
        },
        busy = { active || job?.isActive == true },
    )

    /** Drops a pull that was cut off (the bar's handler was rebuilt without a release). */
    fun reset() {
        job?.cancel()
        job = null
        active = false
        shown = false
        progress = 0f
    }
}

@Composable
fun rememberNewTabPullState(): NewTabPullState {
    val scope = rememberCoroutineScope()
    return remember { NewTabPullState(scope) }
}

/**
 * The sheet over the page: [content] is a non-interactive picture of the new tab (its start page and bar). It enters
 * from the page's side of the bar (from the bottom for a bottom bar, from the top for a top bar) and takes all touches:
 * they are consumed in the initial pass, so nothing inside the sheet ever acts on them.
 */
@Composable
fun NewTabPullLayer(state: NewTabPullState, toolbarTop: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (!state.shown) return
    Box(
        modifier.fillMaxSize()
            .graphicsLayer { translationY = (1f - state.progress) * size.height * (if (toolbarTop) -1f else 1f) }
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
            .clearAndSetSemantics {},
    ) { content() }
}

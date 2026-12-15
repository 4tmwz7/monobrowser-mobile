package com.voluene.monobrowser.ui.browser

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.ElementPickerUi
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.cutoutPadding
import com.voluene.monobrowser.ui.common.maxWidth
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.MonoShape

/**
 * "Remove element" mode: while it runs, the page behind shows an outline round the touched element (drawn by the page
 * script) and this bar sits at the bottom: what is selected (`tag.class` and the selector), Wider / Narrower (parent /
 * back), Preview (hide it for a moment), Remove and Cancel. The picker ends when the tab is not the one on screen any more
 * or when [suspended] (a screen, sheet, menu or dialog opens over the page; picture-in-picture): the layer is composed below
 * those, and its Back handler is only created while picking, so Back closes the picker first. While a rule is being saved
 * nothing cancels it (the controller ignores Cancel until the save is done).
 */
@Composable
fun ElementPickerLayer(manager: TabManager, activeTabId: Long, suspended: Boolean) {
    val ui by manager.elementPickerUi.collectAsState()
    val state = ui ?: return
    if (state.tabId != activeTabId || suspended) {
        // Keyed on busy too: a save that fails while the picker is out of sight must still end it.
        LaunchedEffect(state.tabId, activeTabId, suspended, state.busy) { manager.cancelElementPicker() }
        return
    }
    BackHandler { manager.cancelElementPicker() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        ElementPickerBar(
            state,
            onWider = manager::elementPickerWider,
            onNarrower = manager::elementPickerNarrower,
            onPreview = manager::elementPickerPreview,
            onRemove = manager::elementPickerRemove,
            onCancel = manager::cancelElementPicker,
        )
    }
}

@Composable
private fun ElementPickerBar(
    state: ElementPickerUi,
    onWider: () -> Unit,
    onNarrower: () -> Unit,
    onPreview: () -> Unit,
    onRemove: () -> Unit,
    onCancel: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val shape = MonoShape.container
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    val selected = state.selector != null
    AnimatedVisibility(
        visibleState = shown,
        enter = slideInVertically(tokens.motion.slideSpring) { it } + fadeIn(tokens.motion.enterTween(tokens.motion.fadeInMs)),
    ) {
        Column(
            Modifier.cutoutPadding().navigationBarsPadding().padding(8.dp).maxWidth(560)
                .then(if (tokens.elevation > 0.dp) Modifier.shadow(tokens.elevation, shape) else Modifier)
                .background(tokens.surface(scheme), shape)
                .then(if (tokens.dividers) Modifier.border(1.dp, scheme.outline, shape) else Modifier)
                // The bar is a surface of its own: being the hit target, it keeps taps, swipes and drags from what is below it.
                // Nothing is consumed here: consuming moves in the Main pass (after the buttons) would cancel their clicks.
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    when {
                        state.failed -> stringResource(R.string.picker_failed)
                        state.label != null -> state.label
                        else -> stringResource(R.string.picker_hint)
                    },
                    color = scheme.onBackground, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    fontFamily = if (state.label != null && !state.failed) FontFamily.Monospace else FontFamily.Default,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    state.selector ?: stringResource(R.string.picker_hint_more, state.host),
                    color = scheme.onBackground.copy(alpha = 0.6f), fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MonoButton(stringResource(R.string.picker_wider), onWider, Modifier.weight(1f), enabled = state.canWider && !state.busy, horizontalPadding = 8.dp)
                MonoButton(stringResource(R.string.picker_narrower), onNarrower, Modifier.weight(1f), enabled = state.canNarrower && !state.busy, horizontalPadding = 8.dp)
                MonoButton(
                    stringResource(if (state.previewing) R.string.picker_preview_off else R.string.picker_preview), onPreview, Modifier.weight(1f),
                    enabled = selected && !state.busy, horizontalPadding = 8.dp,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MonoButton(stringResource(R.string.picker_cancel), onCancel, Modifier.weight(1f), enabled = !state.busy)
                MonoButton(stringResource(R.string.picker_remove), onRemove, Modifier.weight(1f), inverted = true, enabled = selected && !state.busy)
            }
        }
    }
}

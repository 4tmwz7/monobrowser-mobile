package com.voluene.monobrowser.ui.browser

import androidx.compose.foundation.layout.heightIn

import com.voluene.monobrowser.ui.common.rememberScreenAwareShape
import androidx.compose.ui.draw.clip
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import com.voluene.monobrowser.ui.common.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.FindState
import com.voluene.monobrowser.ui.common.Motion

/**
 * [FindBar] with motion: rises a little from the bottom edge, where it lives, and sinks back. While it leaves it shows
 * its last state, gives the keyboard up at once and no longer reacts.
 */
@Composable
fun AnimatedFindBar(state: FindState?, onQuery: (String) -> Unit, onNext: (Boolean) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val held = remember { arrayOfNulls<FindState>(1) }
    val session = remember { intArrayOf(0) }
    // Opened again while it still leaves: a fresh bar, not the old text.
    val open = remember(state != null) { if (state != null) session[0]++; state != null }
    if (state != null) held[0] = state
    val focus = LocalFocusManager.current
    AnimatedVisibility(
        open, modifier,
        enter = slideInVertically(Motion.enterTween(Motion.COUNT_IN_MS)) { it / 2 } + fadeIn(tween(Motion.FADE_OUT_MS, easing = Motion.Standard)),
        exit = slideOutVertically(Motion.exitTween(Motion.FADE_OUT_MS)) { it / 2 } + fadeOut(tween(Motion.FADE_OUT_MS, easing = Motion.Standard)),
    ) {
        val shown = state ?: held[0] ?: return@AnimatedVisibility
        LaunchedEffect(open) { if (!open) focus.clearFocus() }
        key(session[0]) {
            FindBar(shown, onQuery = { if (open) onQuery(it) }, onNext = { if (open) onNext(it) }, onClose = onClose)
        }
    }
}

/** Find-in-page bar. It is drawn over the page (bottom-left); it never shrinks the page. */
@Composable
fun FindBar(
    state: FindState,
    onQuery: (String) -> Unit,
    onNext: (Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    var text by remember { mutableStateOf(TextFieldValue(state.query, TextRange(state.query.length))) }
    val focus = remember { FocusRequester() }
    // Opened, and Ctrl+F again: the field takes focus and its text is selected, ready to be replaced.
    LaunchedEffect(state.focusEpoch) {
        focus.requestFocus()
        text = text.copy(selection = TextRange(0, text.text.length))
    }
    val corners = rememberScreenAwareShape()
    Row(
        modifier.then(corners.modifier).clip(corners.shape).background(scheme.background, corners.shape).border(1.dp, scheme.outline, corners.shape).padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).heightIn(min = 36.dp), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                value = text,
                onValueChange = { new -> val changed = new.text != text.text; text = new; if (changed) onQuery(new.text) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onBackground),
                cursorBrush = SolidColor(scheme.onBackground),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onNext(true) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { event ->
                    // Enter = next match, Shift+Enter = previous (also from a hardware keyboard, where the IME action may not fire).
                    val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
                    if (enter && event.type == KeyEventType.KeyDown) onNext(!event.isShiftPressed)
                    enter
                },
                decorationBox = { inner ->
                    if (text.text.isEmpty()) Text(stringResource(R.string.find_hint), color = scheme.onBackground.copy(alpha = 0.5f), fontSize = 14.sp, maxLines = 1)
                    inner()
                },
            )
        }
        if (text.text.isNotEmpty()) {
            Text(
                stringResource(R.string.find_count, state.active, state.total),
                color = scheme.onBackground, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        FindButton(Icons.Default.KeyboardArrowUp, R.string.find_previous) { onNext(false) }
        FindButton(Icons.Default.KeyboardArrowDown, R.string.find_next) { onNext(true) }
        FindButton(Icons.Default.Close, R.string.find_close, onClose)
    }
}

@Composable
private fun FindButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
        Icon(icon, stringResource(label), tint = MaterialTheme.colorScheme.onBackground)
    }
}

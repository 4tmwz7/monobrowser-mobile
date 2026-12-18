package com.voluene.monobrowser.ui.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.MonoShape

/**
 * The way back to a bar the user hid ("Hide bar"): a small tab at the edge the bar lives on, with an arrow towards the
 * page. A tap, or pulling it away from the edge, brings the bar back. It is small, so it
 * covers next to nothing of the page.
 */
@Composable
internal fun BarHandle(visible: Boolean, fromTop: Boolean, onShow: () -> Unit, modifier: Modifier = Modifier) {
    val show by rememberUpdatedState(onShow)
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val shape = MonoShape.small
    AnimatedVisibility(
        visible, modifier,
        enter = fadeIn(tokens.motion.enterTween()) + slideInVertically(tokens.motion.enterTween()) { if (fromTop) -it else it },
        exit = fadeOut(tokens.motion.exitTween()) + slideOutVertically(tokens.motion.exitTween()) { if (fromTop) -it else it },
    ) {
        // The touch target (72 x 40 dp) is larger than the drawn tab, which stays slim.
        Box(
            Modifier.size(width = 72.dp, height = 40.dp)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.bar_show_handle), onClick = { show() })
                .pointerInput(fromTop) {
                    var pulled = 0f
                    detectVerticalDragGestures(onDragStart = { pulled = 0f }) { change, dy ->
                        // Pulled away from its edge (up at the bottom, down at the top) by a little: the bar comes back.
                        pulled += if (fromTop) dy else -dy
                        if (pulled > HANDLE_PULL_DP * density) { change.consume(); pulled = Float.NEGATIVE_INFINITY; show() }
                    }
                },
            contentAlignment = if (fromTop) Alignment.TopCenter else Alignment.BottomCenter,
        ) {
            Box(
                Modifier.padding(vertical = 4.dp).size(width = 56.dp, height = 24.dp).clip(shape)
                    .background(tokens.surface(scheme), shape)
                    .then(if (tokens.dividers) Modifier.border(1.dp, scheme.outline, shape) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (fromTop) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                    contentDescription = null, // the clickable box above carries the label
                    tint = scheme.onBackground, modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** How far the handle is pulled away from its edge before the bar comes back. */
private const val HANDLE_PULL_DP = 24f

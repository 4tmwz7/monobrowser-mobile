package com.voluene.monobrowser.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon

/** The hand cursor of a mouse over something clickable (disabled ones keep the arrow). */
fun Modifier.handCursor(enabled: Boolean = true): Modifier = pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)

/**
 * Material's IconButton with the hand cursor for a mouse (DeX): every icon button of the app imports this one, so no
 * call site has to remember the cursor.
 */
@Composable
fun IconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    androidx.compose.material3.IconButton(onClick = onClick, modifier = modifier.handCursor(enabled), enabled = enabled, content = content)
}

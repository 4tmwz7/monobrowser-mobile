package com.voluene.monobrowser.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput

/** The mouse buttons other than the primary one that [mouseButtons] reacts to. */
enum class MouseButton { SECONDARY, MIDDLE }

/** Pure decision: which extra button a press is (null = a plain left click or a chord of buttons). */
fun classifyMouseButtons(primary: Boolean, secondary: Boolean, tertiary: Boolean): MouseButton? = when {
    primary -> null
    secondary && !tertiary -> MouseButton.SECONDARY
    tertiary && !secondary -> MouseButton.MIDDLE
    else -> null
}

/**
 * Mouse parity for touch UI: a right click (secondary button) runs [onSecondary], which is the same action as the
 * element's long press (its menu); a middle click runs [onMiddle]. Both fire on press, and the press is consumed so
 * the element's own click / long press / drag does not also react (and the system does not turn a right click into
 * Back). Touch and a plain left click are never touched. Null = that button is left alone.
 */
@Composable
fun Modifier.mouseButtons(onSecondary: (() -> Unit)? = null, onMiddle: (() -> Unit)? = null): Modifier {
    if (onSecondary == null && onMiddle == null) return this
    val secondary by rememberUpdatedState(onSecondary)
    val middle by rememberUpdatedState(onMiddle)
    return pointerInput(onSecondary != null, onMiddle != null) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type != PointerEventType.Press) continue
                val change = event.changes.firstOrNull() ?: continue
                if (change.type != PointerType.Mouse) continue
                val buttons = event.buttons
                val action = when (classifyMouseButtons(buttons.isPrimaryPressed, buttons.isSecondaryPressed, buttons.isTertiaryPressed)) {
                    MouseButton.SECONDARY -> secondary
                    MouseButton.MIDDLE -> middle
                    null -> null
                } ?: continue
                event.changes.forEach { it.consume() }
                action()
            }
        }
    }
}

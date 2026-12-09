package com.voluene.monobrowser.ui.common

import com.voluene.monobrowser.ui.theme.MonoShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlinx.coroutines.delay

/** Where a tooltip hangs from its element. */
enum class TooltipSide { BELOW, RIGHT }

/**
 * Tooltip for a mouse: after the pointer rests on the element for [HOVER_DELAY_MS] a small monochrome box shows [title]
 * and [subtitle]; any press or leaving the element hides it. [content] gets whether the pointer is over the element
 * (hover-only buttons use it). A touch never shows it (touch has no hover). [enabled] false shows nothing.
 */
@Composable
fun HoverTooltip(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    side: TooltipSide = TooltipSide.BELOW,
    content: @Composable (hovered: Boolean) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var shown by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    LaunchedEffect(hovered, enabled) {
        shown = false
        pressed = false
        if (hovered && enabled) {
            delay(HOVER_DELAY_MS)
            if (!pressed) shown = true
        }
    }
    val scheme = MaterialTheme.colorScheme
    val margin = with(androidx.compose.ui.platform.LocalDensity.current) { 6.dp.roundToPx() }
    Box(
        modifier.hoverable(source).pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Press) {
                        pressed = true
                        shown = false
                    }
                }
            }
        },
    ) {
        content(hovered)
        if (shown && title.isNotBlank()) {
            val provider = remember(side, margin) {
                object : PopupPositionProvider {
                    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                        val o = if (side == TooltipSide.BELOW) {
                            PopupPlacement.below(anchorBounds.left, anchorBounds.top, anchorBounds.bottom, popupContentSize.width, popupContentSize.height, windowSize.width, windowSize.height, margin, 4)
                        } else {
                            PopupPlacement.beside(anchorBounds.left, anchorBounds.top, anchorBounds.right, popupContentSize.width, popupContentSize.height, windowSize.width, windowSize.height, margin, 4)
                        }
                        return IntOffset(o.x, o.y)
                    }
                }
            }
            Popup(popupPositionProvider = provider) {
                Column(Modifier.widthIn(max = 360.dp).background(scheme.onBackground, MonoShape.small).border(1.dp, scheme.background, MonoShape.small).padding(horizontal = 8.dp, vertical = 5.dp)) {
                    Text(title, color = scheme.background, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) {
                        Text(subtitle, color = scheme.background.copy(alpha = 0.7f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private const val HOVER_DELAY_MS = 600L

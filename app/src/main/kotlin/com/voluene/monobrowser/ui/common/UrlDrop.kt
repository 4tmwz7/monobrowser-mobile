package com.voluene.monobrowser.ui.common

import android.content.ClipData
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.voluene.monobrowser.browser.DropIntake

/** What a drop carries as [DropIntake] sees it (null = nothing usable). Reads only text, never a `content:` stream. */
fun ClipData.dropText(): String? {
    val uris = ArrayList<String>()
    val texts = ArrayList<String>()
    val htmls = ArrayList<String>()
    for (i in 0 until itemCount) {
        val item = getItemAt(i)
        item.uri?.takeIf { it.scheme.equals("http", true) || it.scheme.equals("https", true) }?.let { uris += it.toString() }
        item.text?.let { texts += it.toString() }
        // A text/uri-list may come as the item's text (several lines, # comments): DropIntake reads its links.
        if (description.hasMimeType("text/uri-list")) item.text?.let { uris += it.toString() }
        item.htmlText?.let { htmls += it }
    }
    return DropIntake.extract(uris, texts, htmls)
}

/**
 * Makes the element take a dropped link or text ([onText]; null = not a target): the border goes from 1 dp (a drag
 * that could be dropped here is under way) to 2 dp (it is over this element), in the text colour. Only the three text
 * MIME types light it up, so a dragged file never does.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.urlDropOn(onText: ((String) -> Unit)?): Modifier {
    if (onText == null) return this
    val current by rememberUpdatedState(onText)
    var armed by remember { mutableStateOf(false) }
    var over by remember { mutableStateOf(false) }
    val target = remember {
        object : DragAndDropTarget {
            override fun onStarted(event: DragAndDropEvent) { armed = true }
            override fun onEntered(event: DragAndDropEvent) { over = true }
            override fun onExited(event: DragAndDropEvent) { over = false }
            override fun onEnded(event: DragAndDropEvent) { armed = false; over = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                armed = false
                over = false
                val text = event.toAndroidDragEvent().clipData?.dropText() ?: return false
                current(text)
                return true
            }
        }
    }
    val color = MaterialTheme.colorScheme.onBackground
    return this
        .dragAndDropTarget(shouldStartDragAndDrop = { DropIntake.accepts(it.mimeTypes()) }, target = target)
        .drawWithContent {
            drawContent()
            if (armed || over) {
                val w = (if (over) 2.dp else 1.dp).toPx()
                drawRect(color, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), style = Stroke(w))
            }
        }
}

/** [urlDropOn] for a tab (a drop loads into that tab). */
@Composable
fun Modifier.tabDropOn(onText: ((String) -> Unit)?): Modifier = urlDropOn(onText)

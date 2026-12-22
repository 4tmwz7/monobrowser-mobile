package com.voluene.monobrowser.ui.browser

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.HighlightUi
import com.voluene.monobrowser.browser.Tab
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.highlights.Highlight
import com.voluene.monobrowser.highlights.HighlightOps
import com.voluene.monobrowser.highlights.HighlightUrl
import com.voluene.monobrowser.highlights.PageHighlights
import com.voluene.monobrowser.ui.common.HairLine
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoDialog
import com.voluene.monobrowser.ui.theme.MonoShape

/**
 * What the highlights feature shows over a page: the menu of a tapped highlight, its note editor and "Highlights on this
 * page" (see [com.voluene.monobrowser.browser.HighlightController]). Closes itself when its tab, its page or its highlight
 * is gone, or when the tab is a locked private one. [openNote] opens a note in the notes screen.
 */
@Composable
fun HighlightsLayer(
    manager: TabManager,
    privateLocked: Boolean,
    shareText: (String) -> Unit,
    openNote: (String) -> Unit,
) {
    val ui by manager.highlightUi.collectAsState()
    val saved by manager.highlights.collectAsState()
    val inMemory by manager.privateHighlights.collectAsState()
    val state = ui ?: return
    val tabs by manager.tabs.collectAsState()
    val tab = tabs.firstOrNull { it.id == state.tabId }
    val page = tab?.let { t -> HighlightUrl.key(t.url)?.let { HighlightOps.page(if (t.isPrivate) inMemory else saved, it) } }
    val highlightId = highlightIdOf(state)
    val highlight = highlightId?.let { id -> page?.highlights?.firstOrNull { it.id == id } }
    if (tab == null || (tab.isPrivate && privateLocked) || (highlightId != null && highlight == null)) {
        LaunchedEffect(state) { manager.dismissHighlightUi() }
        return
    }
    when (state) {
        is HighlightUi.Menu -> HighlightMenu(manager, tab, page!!, highlight!!, shareText)
        is HighlightUi.NoteEdit -> HighlightNoteDialog(
            initial = highlight!!.note,
            onSave = { manager.setHighlightNote(tab.id, highlight.id, it) },
            onDismiss = manager::dismissHighlightUi,
        )
        is HighlightUi.PageList -> HighlightList(manager, tab, page, openNote)
    }
}

private fun highlightIdOf(state: HighlightUi): String? = when (state) {
    is HighlightUi.Menu -> state.highlightId
    is HighlightUi.NoteEdit -> state.highlightId
    is HighlightUi.PageList -> null
}

/** Tap on a highlight: show it on the page, add / edit its note, copy, share, remove. */
@Composable
private fun HighlightMenu(manager: TabManager, tab: Tab, page: PageHighlights, h: Highlight, shareText: (String) -> Unit) {
    val entries = listOf(
        MenuEntry(R.string.highlight_show) { manager.revealHighlight(tab.id, h.id) },
        MenuEntry(if (h.note.isBlank()) R.string.highlight_note_add else R.string.highlight_note_edit) { manager.editHighlightNote(tab.id, h.id) },
        MenuEntry(R.string.highlight_copy) { manager.copyText(h.quote) },
        MenuEntry(R.string.highlight_share) { shareText(h.quote + "\n" + page.url) },
        MenuEntry(R.string.highlight_remove) { manager.removeHighlight(tab.id, h.id) },
    )
    BrowserMenu(entries, onDismiss = manager::dismissHighlightUi, header = h.quote.take(160))
}

/** The note of a highlight: a multi-line field (the note becomes the paragraph under the quote in the page's Markdown note). */
@Composable
private fun HighlightNoteDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    MonoDialog(onDismiss) {
        Text(stringResource(R.string.highlight_note_title), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.fillMaxWidth().heightIn(min = 120.dp).border(1.dp, scheme.outline, MonoShape.medium).padding(10.dp)) {
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(HighlightOps.MAX_NOTE) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onBackground),
                cursorBrush = SolidColor(scheme.onBackground),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                decorationBox = { inner ->
                    if (text.isEmpty()) Text(stringResource(R.string.highlight_note_hint), color = scheme.onBackground.copy(alpha = 0.5f), fontSize = 14.sp)
                    inner()
                },
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.dialog_cancel), onDismiss, Modifier.weight(1f))
            MonoButton(stringResource(R.string.highlight_note_save), { onSave(text); onDismiss() }, Modifier.weight(1f), inverted = true)
        }
    }
}

/** "Highlights on this page": every highlight with its note; a tap opens its menu, "Open note" the page's Markdown note. */
@Composable
private fun HighlightList(manager: TabManager, tab: Tab, page: PageHighlights?, openNote: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val items = page?.highlights.orEmpty()
    val noteId by androidx.compose.runtime.produceState<String?>(null, manager, tab.id, tab.isPrivate, items.size) {
        value = if (tab.isPrivate || items.isEmpty()) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { manager.highlightNoteId(tab.id) }
    }
    MonoDialog(manager::dismissHighlightUi) {
        Text(
            stringResource(R.string.highlights_page_title, items.size), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold,
        )
        if (tab.isPrivate) {
            Text(stringResource(R.string.highlights_private), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 12.sp)
        }
        if (items.isEmpty()) {
            Text(stringResource(R.string.highlights_empty), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 14.sp)
        } else {
            Column {
                items.forEachIndexed { index, h ->
                    if (index > 0) HairLine()
                    Column(Modifier.fillMaxWidth().clickable { manager.openHighlightMenu(tab.id, h.id) }.padding(vertical = 10.dp)) {
                        Text(h.quote, color = scheme.onBackground, fontSize = 14.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (h.note.isNotBlank()) {
                            Text(
                                h.note, color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 12.sp, fontStyle = FontStyle.Italic,
                                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.action_close), manager::dismissHighlightUi, Modifier.weight(1f))
            noteId?.let { id ->
                MonoButton(stringResource(R.string.highlights_open_note), { manager.dismissHighlightUi(); openNote(id) }, Modifier.weight(1f), inverted = true)
            }
        }
    }
}

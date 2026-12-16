package com.voluene.monobrowser.ui.palette

import com.voluene.monobrowser.ui.common.handCursor
import com.voluene.monobrowser.ui.common.cutoutPadding
import com.voluene.monobrowser.ui.common.maxWidth
import androidx.compose.foundation.layout.heightIn

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import com.voluene.monobrowser.ui.common.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.search.SearchShortcut
import com.voluene.monobrowser.search.SearchShortcuts
import com.voluene.monobrowser.util.UrlUtils
import com.voluene.monobrowser.ui.theme.accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private sealed interface PaletteRow {
    data class Header(val section: PaletteSection) : PaletteRow
    data class Item(val result: PaletteResult, val index: Int) : PaletteRow
}

/** Tells a real mouse movement from the list scrolling under a resting pointer (which also produces hover events). */
private class HoverGate {
    private var lastMoveMs = 0L
    private var x = Float.NaN
    private var y = Float.NaN
    fun moved(px: Float, py: Float) {
        if (px != x || py != y) { x = px; y = py; lastMoveMs = android.os.SystemClock.uptimeMillis() }
    }
    fun recentlyMoved() = android.os.SystemClock.uptimeMillis() - lastMoveMs < 150
}

/**
 * Full-screen command palette: one input; results grouped as Go/Search, open tabs, bookmarks, history and
 * actions ([PaletteEngine]). Up/Down (and the mouse) move the highlighted row, Enter / the keyboard "Go" key runs it
 * (Alt+Enter in a new tab, Ctrl+Enter completes a bare word to www.word.com). With the toolbar at the bottom the
 * input is at the bottom and the list grows upwards (first result next to the input); with the toolbar on
 * top it is the other way round.
 */
@Composable
fun PaletteScreen(
    initialText: String,
    toolbarTop: Boolean,
    tabs: List<PaletteTab>,
    bookmarks: List<PaletteLink>,
    actions: List<PaletteAction>,
    historyLookup: suspend (String) -> List<PaletteLink>,
    /** Search suggestions of the engine; null = off (setting, private tab, custom engine). */
    suggestionLookup: (suspend (String) -> List<String>)?,
    /** The search shortcuts in use, and the app's language for their addresses. */
    shortcuts: List<SearchShortcut>,
    language: String,
    /** The tab the address belongs to (never offered to switch to) and whether it is private. */
    currentTabId: Long,
    privateTab: Boolean,
    /** [newTab]: Alt+Enter, open the page in a new tab instead of this one. */
    onResult: (PaletteResult, newTab: Boolean) -> Unit,
    onDismiss: () -> Unit,
    /** Grows when Ctrl+L / F6 is pressed while the palette is already open: the field takes focus and selects its text. */
    focusEpoch: Int = 0,
) {
    val scheme = MaterialTheme.colorScheme
    var field by remember { mutableStateOf(TextFieldValue(initialText, TextRange(0, initialText.length))) }
    var history by remember { mutableStateOf<List<PaletteLink>>(emptyList()) }
    val focus = remember { FocusRequester() }
    val query = field.text

    LaunchedEffect(focusEpoch) {
        focus.requestFocus()
        if (focusEpoch > 0) field = field.copy(selection = TextRange(0, field.text.length))
    }
    val showingInitialUrl = initialText.isNotEmpty() && query == initialText &&
        field.selection.start == 0 && field.selection.end == initialText.length
    LaunchedEffect(query, showingInitialUrl) {
        // Commands do not search history; an untouched pre-selected page URL skips the full-table LIKE scan.
        if (PaletteEngine.isCommand(query) || showingInitialUrl) { history = emptyList(); return@LaunchedEffect }
        if (query.isNotBlank()) delay(80) // debounce typing
        history = withContext(Dispatchers.IO) { historyLookup(query.trim()) }
    }

    val shortcut = remember(query, shortcuts, language) { SearchShortcuts.match(query, shortcuts, language) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(query) {
        val lookup = suggestionLookup
        if (lookup == null || query.isBlank() || shortcut != null || PaletteEngine.isCommand(query) || !PaletteEngine.isSearchInput(query)) { suggestions = emptyList(); return@LaunchedEffect }
        delay(150) // debounce: only ask once typing pauses
        suggestions = lookup(query.trim())
    }
    // Only for typed text, not for the pre-selected address of the page.
    val switchTabs = remember(query, tabs, currentTabId, privateTab, showingInitialUrl) {
        if (showingInitialUrl || PaletteEngine.isCommand(query)) emptyList()
        else PaletteEngine.matchOpenTabs(query, tabs, currentTabId, privateTab)
    }
    val results = remember(query, history, tabs, bookmarks, actions, suggestions, shortcut, switchTabs) {
        PaletteEngine.addressBar(query, tabs, bookmarks, history, actions, suggestions, shortcut, switchTabs)
    }
    // "Refine": the suggestion goes into the field so it can be extended.
    val refine: (String) -> Unit = { text -> field = TextFieldValue("$text ", TextRange(text.length + 1)) }
    val rows = remember(results, toolbarTop) { buildRows(results, headersAfterItems = !toolbarTop) }

    // Highlighted row: the user's pick (kept while the list is rebuilt), else the first. A new query starts over.
    var picked by remember(query) { mutableStateOf<PaletteResult?>(null) }
    val selected = PaletteKeys.indexOf(results, picked)
    val listState = rememberLazyListState()
    val hoverGate = remember { HoverGate() }
    val selectedRow = remember(rows, selected) { rows.indexOfFirst { it is PaletteRow.Item && it.index == selected } }
    LaunchedEffect(selectedRow) {
        // A row that is not on screen at all (wrap-around, long list); partly hidden ones scroll themselves into view.
        if (selectedRow >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == selectedRow }) listState.scrollToItem(selectedRow)
    }
    // The list grows towards the top when the toolbar is at the bottom: "down" on screen is then the lower index.
    fun moveSelection(down: Boolean) {
        picked = results.getOrNull(PaletteKeys.move(selected, if (down == toolbarTop) 1 else -1, results.size))
    }
    fun runSelected(newTab: Boolean, completeWord: Boolean) {
        val completed = if (completeWord) PaletteKeys.bareWordUrl(query) else null
        val result = if (completed != null) PaletteResult.Go(completed, isSearch = false) else results.getOrNull(selected)
        result?.let { onResult(it, newTab) }
    }

    // Wide windows (DeX, tablets): a centred command palette of readable width over the page, not a 1900 dp strip.
    val maxWidth = com.voluene.monobrowser.ui.common.rememberWindowClass().contentMaxWidthDp
    val input: @Composable () -> Unit = {
        Row(
            Modifier.maxWidth(maxWidth).background(scheme.background).padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onDismiss) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_close), tint = scheme.onBackground)
            }
            Box(Modifier.weight(1f).heightIn(min = 44.dp).border(1.dp, scheme.outline, com.voluene.monobrowser.ui.theme.MonoShape.medium).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    value = field,
                    onValueChange = { field = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onBackground),
                    cursorBrush = SolidColor(scheme.onBackground),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { runSelected(newTab = false, completeWord = false) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { event ->
                        val plain = !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed
                        val handled = when (event.key) {
                            Key.DirectionDown, Key.DirectionUp -> plain
                            Key.Enter, Key.NumPadEnter -> true
                            else -> false
                        }
                        if (handled && event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.DirectionDown -> moveSelection(down = true)
                                Key.DirectionUp -> moveSelection(down = false)
                                else -> runSelected(newTab = event.isAltPressed, completeWord = event.isCtrlPressed)
                            }
                        }
                        handled
                    },
                    decorationBox = { inner ->
                        if (query.isEmpty()) Text(stringResource(R.string.palette_hint), color = scheme.onBackground.copy(alpha = 0.5f), fontSize = 16.sp, maxLines = 1)
                        inner()
                    },
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { field = TextFieldValue("") }) {
                    Icon(Icons.Default.Close, stringResource(R.string.palette_clear), tint = scheme.onBackground)
                }
            }
        }
    }

    val list: @Composable (Modifier) -> Unit = { modifier ->
        LazyColumn(modifier.maxWidth(maxWidth), state = listState, reverseLayout = !toolbarTop) {
            items(
                rows,
                key = { row -> when (row) { is PaletteRow.Header -> "h-${row.section}"; is PaletteRow.Item -> "i-${row.index}" } },
                contentType = { row -> if (row is PaletteRow.Header) "header" else "item" },
            ) { row ->
                when (row) {
                    is PaletteRow.Header -> SectionLabel(row.section)
                    is PaletteRow.Item -> ResultRow(
                        row.result, selected = row.index == selected, hoverGate = hoverGate, onHover = { picked = row.result },
                        onRefine = refine,
                    ) { onResult(row.result, false) }
                }
            }
            // The edge between the results and the page (after the last row, whichever way the list grows).
            if (rows.isNotEmpty()) item(key = "edge") { Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outline)) }
        }
    }

    // Only the field and the results are opaque: the page stays visible around them, and a tap on it closes.
    val outside = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(
        Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.18f))
            .clickable(interactionSource = outside, indication = null, onClick = onDismiss)
            .pointerInput(hoverGate) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: continue
                        if (change.type == PointerType.Mouse && (event.type == PointerEventType.Move || event.type == PointerEventType.Enter)) {
                            hoverGate.moved(change.position.x, change.position.y)
                        }
                    }
                }
            }
            .then(if (toolbarTop) Modifier.statusBarsPadding() else Modifier.statusBarsPadding().navigationBarsPadding().imePadding())
            .cutoutPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (toolbarTop) {
            input()
            Box(Modifier.maxWidth(maxWidth).height(1.dp).background(scheme.outline))
            list(Modifier.weight(1f).navigationBarsPadding().imePadding())
        } else {
            list(Modifier.weight(1f))
            Box(Modifier.maxWidth(maxWidth).height(1.dp).background(scheme.outline))
            input()
        }
    }
}

private fun buildRows(results: List<PaletteResult>, headersAfterItems: Boolean): List<PaletteRow> {
    val rows = ArrayList<PaletteRow>()
    var i = 0
    while (i < results.size) {
        val section = results[i].section()
        var j = i
        while (j < results.size && results[j].section() == section) j++
        val items = (i until j).map { PaletteRow.Item(results[it], it) }
        // Go/Search needs no header. In the reversed (bottom) layout the header goes after its items so it is drawn above them.
        if (section == PaletteSection.GO) rows.addAll(items)
        else if (headersAfterItems) { rows.addAll(items); rows.add(PaletteRow.Header(section)) }
        else { rows.add(PaletteRow.Header(section)); rows.addAll(items) }
        i = j
    }
    return rows
}

@Composable
private fun SectionLabel(section: PaletteSection) {
    val scheme = MaterialTheme.colorScheme
    val label = when (section) {
        PaletteSection.GO -> R.string.palette_section_go
        PaletteSection.TABS -> R.string.palette_section_tabs
        PaletteSection.BOOKMARKS -> R.string.palette_section_bookmarks
        PaletteSection.HISTORY -> R.string.palette_section_history
        PaletteSection.ACTIONS -> R.string.palette_section_actions
    }
    Text(
        stringResource(label).uppercase(), color = scheme.onBackground.copy(alpha = 0.6f), fontSize = 11.sp,
        fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
        modifier = Modifier.fillMaxWidth().background(scheme.surfaceVariant).padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
private fun ResultRow(
    result: PaletteResult,
    selected: Boolean,
    hoverGate: HoverGate,
    onHover: () -> Unit,
    onRefine: (String) -> Unit,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) { if (selected) bringIntoView.bringIntoView() }
    val hover by rememberUpdatedState(onHover)
    val (title, subtitle) = when (result) {
        is PaletteResult.Go ->
            stringResource(if (result.isSearch) R.string.palette_search_for else R.string.palette_go_to, result.input) to ""
        is PaletteResult.Shortcut ->
            stringResource(R.string.search_shortcuts_row, result.match.shortcut.label, result.match.query) to
                UrlUtils.shortUrlLabel(result.match.url)
        is PaletteResult.Suggestion -> result.text to ""
        is PaletteResult.OpenTab -> result.tab.title.ifBlank { UrlUtils.shortUrlLabel(result.tab.url).ifBlank { stringResource(R.string.tab_untitled) } } to
            listOfNotNull(
                stringResource(R.string.search_switch_to_tab),
                result.tab.workspace.takeIf { it.isNotBlank() },
                stringResource(R.string.tab_private_marker).takeIf { result.tab.isPrivate },
                UrlUtils.shortUrlLabel(result.tab.url).takeIf { it.isNotBlank() },
            ).joinToString("  ·  ")
        is PaletteResult.Bookmark -> result.link.title.ifBlank { UrlUtils.shortUrlLabel(result.link.url) } to
            listOf(result.link.folder, UrlUtils.shortUrlLabel(result.link.url)).filter { it.isNotBlank() }.joinToString("  \u00b7  ")
        is PaletteResult.History -> result.link.title.ifBlank { UrlUtils.shortUrlLabel(result.link.url) } to UrlUtils.shortUrlLabel(result.link.url)
        is PaletteResult.Run -> result.action.label to
            listOf(result.action.hint, "/" + PaletteEngine.slug(result.action.label)).filter { it.isNotBlank() }.joinToString("  \u00b7  ")
    }
    Row(
        Modifier.fillMaxWidth().bringIntoViewRequester(bringIntoView)
            .background(if (selected) scheme.surfaceVariant else scheme.background)
            .pointerInput(hoverGate) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: continue
                        if (change.type == PointerType.Mouse && (event.type == PointerEventType.Move || event.type == PointerEventType.Enter) &&
                            hoverGate.recentlyMoved()
                        ) hover()
                    }
                }
            }
            .clickable(onClick = onClick).handCursor()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Square marker: filled for the highlighted row, the one that the Go / Enter key executes.
        Box(Modifier.size(8.dp).border(1.dp, if (selected) accent.fill else scheme.onBackground, RectangleShape).background(if (selected) accent.fill else scheme.background))
        Column(Modifier.weight(1f)) {
            Text(title, color = scheme.onBackground, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, color = scheme.onBackground.copy(alpha = 0.65f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (result is PaletteResult.Suggestion) {
            val label = stringResource(R.string.palette_refine, result.text)
            Box(
                Modifier.size(36.dp).clickable(onClickLabel = label) { onRefine(result.text) },
                contentAlignment = Alignment.Center,
            ) { Text("\u2196", color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 18.sp) }
        }
    }
}

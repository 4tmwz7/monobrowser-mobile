package com.voluene.monobrowser.ui.notes

import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.ActivityHost
import com.voluene.monobrowser.notes.EditHistory
import com.voluene.monobrowser.notes.HlSpan
import com.voluene.monobrowser.notes.LineKind
import com.voluene.monobrowser.notes.MarkdownEditing
import com.voluene.monobrowser.notes.MarkdownHighlight
import com.voluene.monobrowser.notes.NoteFormat
import com.voluene.monobrowser.notes.NoteText
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.notes.TextState
import com.voluene.monobrowser.ui.common.ConfirmDialog
import com.voluene.monobrowser.ui.common.HairLine
import com.voluene.monobrowser.ui.common.IconButton
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoDialog
import com.voluene.monobrowser.ui.common.MonoTextField
import com.voluene.monobrowser.ui.common.cutoutPadding
import com.voluene.monobrowser.ui.common.maxWidth
import com.voluene.monobrowser.ui.common.rememberWindowClass
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.MonoShape
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/**
 * Initial editor state for note [id] without blocking on disk I/O. Only an in-memory cache/pending hit counts as
 * loaded; otherwise the editor starts unloaded (read-only, toolbar disabled) and awaits [NotesRepository.readAsync]
 * even if [NotesRepository.notes] does not list [id] yet (the background list load may still be in flight when a note
 * is opened directly from a widget or shortcut).
 */
internal data class NoteEditorSeed(val text: String, val loaded: Boolean)

internal fun initialEditorSeed(repository: NotesRepository, id: String): NoteEditorSeed {
    val cached = repository.readCached(id)
    return if (cached != null) NoteEditorSeed(cached, loaded = true) else NoteEditorSeed("", loaded = false)
}

/** What the editor's overflow menu and dialogs are showing. */
private enum class EditorDialog { NONE, MENU, EXPORT, LINK, DELETE }

/**
 * The note editor: header (Edit / Preview, menu), optional find bar, the text (styled live in Edit: bold, italic, headings,
 * code, links; Markdown marks are dimmed, not hidden), a formatting toolbar above the keyboard, and a footer with the
 * word count and the time of the last save. Typing continues lists on Enter; Undo / Redo keep an in-memory history.
 */
@Composable
internal fun NoteEditor(
    repository: NotesRepository,
    id: String,
    host: ActivityHost?,
    currentPage: Pair<String, String>?,
    onOpenUrl: (String) -> Unit,
    onBack: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val initial = remember(id) { initialEditorSeed(repository, id) }
    var loaded by remember(id) { mutableStateOf(initial.loaded) }
    var value by remember(id) { mutableStateOf(TextFieldValue(initial.text, TextRange(0))) }
    var history by remember(id) { mutableStateOf(EditHistory(TextState(value.text, 0))) }
    // EditHistory is not observable: this counter makes the toolbar re-read canUndo / canRedo.
    var historyTick by remember(id) { mutableIntStateOf(0) }
    var preview by remember(id) { mutableStateOf(false) }
    var dialog by remember { mutableStateOf(EditorDialog.NONE) }
    var linkSeed by remember { mutableStateOf(TextState("", 0)) }
    val focus = remember { FocusRequester() }

    // Time of the last save: the note's file time at first, then the moment after each edit's debounced write.
    var initialText by remember(id) { mutableStateOf(value.text) }
    LaunchedEffect(id) {
        if (!loaded) {
            val text = repository.readAsync(id)
            initialText = text
            value = TextFieldValue(text, TextRange(0))
            history = EditHistory(TextState(text, 0))
            historyTick++
            loaded = true
        }
        if (value.text.isBlank()) focus.requestFocus()
    }
    // A sync replaced the text while the note is open: show it, or the next keystroke would write the old one back. Undo
    // returns to what was here.
    LaunchedEffect(id) {
        repository.synced.collect { ids ->
            if (!loaded || id !in ids) return@collect
            val text = repository.readAsync(id)
            if (text == value.text) return@collect
            val caret = value.selection.end.coerceAtMost(text.length)
            value = TextFieldValue(text, TextRange(caret))
            initialText = text
            history.record(TextState(text, caret), typing = false)
            historyTick++
        }
    }
    var savedAt by remember(id) {
        mutableLongStateOf(repository.notes.value.firstOrNull { it.id == id }?.modified ?: System.currentTimeMillis())
    }
    LaunchedEffect(value.text, loaded) {
        // After the debounced write (see NotesRepository.save); not for merely opening the note.
        if (loaded && value.text != initialText) {
            delay(700)
            while (!repository.isSaved(id)) delay(500) // slow or full storage: do not claim it is saved
            savedAt = System.currentTimeMillis()
        }
    }

    fun current() = TextState(value.text, value.selection.start, value.selection.end)

    /**
     * Shows [next] in the field, saves it and records it in the history ([typing]: a plain keystroke). [field] is the
     * keyboard's own value when [next] is exactly what it sent: it keeps the composing region (autocorrect, swipe typing).
     */
    fun commit(next: TextState, typing: Boolean, field: TextFieldValue? = null) {
        if (!loaded) return
        if (!NoteText.fits(value.text, next.text)) {
            android.widget.Toast.makeText(context, context.getString(R.string.notes_full), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        value = field ?: TextFieldValue(next.text, TextRange(next.start.coerceIn(0, next.text.length), next.end.coerceIn(0, next.text.length)))
        history.record(next, typing)
        historyTick++
        repository.save(id, next.text)
    }

    fun restore(state: TextState?) {
        if (!loaded || state == null) return
        value = TextFieldValue(state.text, TextRange(state.start.coerceIn(0, state.text.length), state.end.coerceIn(0, state.text.length)))
        historyTick++
        repository.save(id, state.text)
    }

    fun onValueChange(new: TextFieldValue) {
        if (!loaded) return
        val old = value
        if (new.text == old.text) {
            value = new
            // Only a moved caret ends a typing group, not a change of the keyboard's composing region.
            if (new.selection != old.selection) history.record(TextState(new.text, new.selection.start, new.selection.end), typing = false)
            return
        }
        var next = TextState(new.text, new.selection.start, new.selection.end)
        var typing = EditHistory.isKeystroke(old.text, new.text)
        var field: TextFieldValue? = new
        // Enter: continue (or end) a list.
        val composing = old.composition
        if (new.selection.collapsed &&
            MarkdownEditing.isEnter(old.text, new.text, new.selection.start, composing?.min ?: -1, composing?.max ?: -1)
        ) {
            MarkdownEditing.onNewline(next)?.let { next = it; typing = false; field = null }
        }
        commit(next, typing, field)
    }

    // Find in note.
    var finding by remember(id) { mutableStateOf(false) }
    var query by remember(id) { mutableStateOf("") }
    var matchIndex by remember(id) { mutableIntStateOf(0) }
    val matches = remember(value.text, query, finding) { if (finding) MarkdownEditing.findAll(value.text, query) else emptyList() }
    if (matchIndex >= matches.size) matchIndex = 0
    val layoutHolder = remember { arrayOfNulls<TextLayoutResult>(1) }
    val scroll = rememberScrollState()
    var viewportHeight by remember { mutableIntStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val matchOffset = matches.getOrNull(matchIndex)
    LaunchedEffect(matchOffset, finding, query) {
        val offset = matchOffset ?: return@LaunchedEffect
        val layout = layoutHolder[0] ?: return@LaunchedEffect
        if (offset > layout.layoutInput.text.length) return@LaunchedEffect
        val top = layout.getBoundingBox(offset.coerceAtMost((layout.layoutInput.text.length - 1).coerceAtLeast(0))).top
        val target = with(density) { top + 16.dp.toPx() } - viewportHeight / 3f
        scroll.animateScrollTo(target.toInt().coerceAtLeast(0))
    }
    val fg = scheme.onBackground
    val codeBackground = scheme.surfaceVariant
    // The styled text is kept per text (not per search state), so stepping through matches does not restyle the note.
    val styleCache = remember(fg, codeBackground) { HighlightCache(fg, codeBackground) }
    val transformation = remember(styleCache, matches, matchIndex, query) {
        NoteTransformation(styleCache, fg, matches, query.length, matchIndex)
    }

    val window = rememberWindowClass()
    Column(
        Modifier.fillMaxSize().background(scheme.background).statusBarsPadding().navigationBarsPadding().imePadding().cutoutPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.maxWidth(window.contentMaxWidthDp).padding(end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.notes_back), tint = scheme.onBackground)
            }
            Text(
                stringResource(R.string.notes_title), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { preview = false; finding = !finding }) {
                Icon(Icons.Default.Search, stringResource(R.string.notes_find), tint = scheme.onBackground)
            }
            MonoButton(stringResource(if (preview) R.string.notes_edit else R.string.notes_preview), { preview = !preview; if (preview) finding = false }, inverted = preview)
            IconButton(onClick = { dialog = EditorDialog.MENU }) {
                Icon(Icons.Default.MoreVert, stringResource(R.string.notes_more), tint = scheme.onBackground)
            }
        }
        HairLine()
        if (finding && !preview) {
            FindBar(
                query = query, onQuery = { query = it; matchIndex = 0 }, count = matches.size, index = matchIndex,
                onPrev = { if (matches.isNotEmpty()) matchIndex = (matchIndex - 1 + matches.size) % matches.size },
                onNext = { if (matches.isNotEmpty()) matchIndex = (matchIndex + 1) % matches.size },
                onClose = {
                    // The caret lands on the match that was shown.
                    matches.getOrNull(matchIndex)?.let { value = TextFieldValue(value.text, TextRange(it, it + query.length)) }
                    finding = false
                },
                modifier = Modifier.maxWidth(window.contentMaxWidthDp),
            )
            HairLine()
        }
        Box(
            Modifier.weight(1f).maxWidth(window.readingMaxWidthDp).onSizeChanged { viewportHeight = it.height }
                .verticalScroll(scroll).padding(16.dp),
        ) {
            if (preview) {
                MarkdownView(
                    value.text, onLink = onOpenUrl,
                    onToggleTask = { line -> MarkdownEditing.toggleTask(value.text, line)?.let { commit(TextState(it, value.selection.start, value.selection.end), typing = false) } },
                )
            } else {
                BasicTextField(
                    value = value,
                    onValueChange = ::onValueChange,
                    readOnly = !loaded,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onBackground),
                    cursorBrush = SolidColor(scheme.onBackground),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    visualTransformation = transformation,
                    onTextLayout = { layoutHolder[0] = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { event ->
                        // Hardware keyboard (DeX, tablets): the usual editing shortcuts.
                        if (!loaded || event.type != KeyEventType.KeyDown || !event.isCtrlPressed) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.Z -> { if (event.isShiftPressed) restore(history.redo()) else restore(history.undo()); true }
                            Key.Y -> { restore(history.redo()); true }
                            Key.B -> { commit(MarkdownEditing.toggleWrap(current(), "**"), false); true }
                            Key.I -> { commit(MarkdownEditing.toggleWrap(current(), "*"), false); true }
                            Key.K -> { linkSeed = current(); dialog = EditorDialog.LINK; true }
                            else -> false
                        }
                    },
                    decorationBox = { inner ->
                        if (loaded && value.text.isEmpty()) Text(stringResource(R.string.notes_hint), color = scheme.onBackground.copy(alpha = 0.5f), fontSize = 16.sp)
                        inner()
                    },
                )
            }
        }
        if (!preview) {
            // historyTick is read here so Undo / Redo enable and disable as the history changes.
            val tick = historyTick
            FormatToolbar(
                enabled = loaded,
                canUndo = tick >= 0 && history.canUndo, canRedo = tick >= 0 && history.canRedo,
                onUndo = { restore(history.undo()) },
                onRedo = { restore(history.redo()) },
                onBold = { commit(MarkdownEditing.toggleWrap(current(), "**"), false) },
                onItalic = { commit(MarkdownEditing.toggleWrap(current(), "*"), false) },
                onHeading = { commit(MarkdownEditing.cycleHeading(current()), false) },
                onBullets = { commit(MarkdownEditing.toggleLinePrefix(current(), LineKind.BULLET), false) },
                onNumbered = { commit(MarkdownEditing.toggleLinePrefix(current(), LineKind.NUMBERED), false) },
                onTask = { commit(MarkdownEditing.toggleLinePrefix(current(), LineKind.TASK), false) },
                onQuote = { commit(MarkdownEditing.toggleLinePrefix(current(), LineKind.QUOTE), false) },
                onCode = { commit(MarkdownEditing.toggleWrap(current(), "`"), false) },
                onLink = { linkSeed = current(); dialog = EditorDialog.LINK },
                onTag = { commit(MarkdownEditing.insertTag(current()), false) },
                modifier = Modifier.maxWidth(window.contentMaxWidthDp),
            )
        }
        HairLine()
        val words = remember(value.text) { MarkdownEditing.wordCount(value.text) }
        val config = LocalConfiguration.current
        val timeFormat = remember(config) { DateFormat.getTimeInstance(DateFormat.SHORT) }
        val savedAtText = remember(savedAt, timeFormat) { timeFormat.format(Date(savedAt)) }
        Row(
            Modifier.maxWidth(window.contentMaxWidthDp).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(stringResource(R.string.notes_word_count, words), color = scheme.onBackground.copy(alpha = 0.6f), fontSize = 12.sp)
            Text(
                stringResource(R.string.notes_saved_at, savedAtText),
                color = scheme.onBackground.copy(alpha = 0.6f), fontSize = 12.sp,
            )
        }
    }

    when (dialog) {
        EditorDialog.NONE -> Unit
        EditorDialog.MENU -> MonoDialog({ dialog = EditorDialog.NONE }) {
            Text(stringResource(R.string.notes_title), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (currentPage != null) {
                MonoButton(
                    stringResource(R.string.notes_insert_page),
                    {
                        dialog = EditorDialog.NONE
                        preview = false
                        commit(MarkdownEditing.insertLink(current(), currentPage.second, currentPage.first), false)
                    },
                    Modifier.fillMaxWidth(), inverted = true, enabled = loaded,
                )
            }
            MonoButton(stringResource(R.string.notes_find), { dialog = EditorDialog.NONE; preview = false; finding = true }, Modifier.fillMaxWidth())
            MonoButton(stringResource(R.string.notes_export), { dialog = EditorDialog.EXPORT }, Modifier.fillMaxWidth(), enabled = loaded && value.text.isNotBlank())
            MonoButton(
                stringResource(R.string.notes_share),
                {
                    dialog = EditorDialog.NONE
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, value.text)
                    context.startActivity(Intent.createChooser(send, context.getString(R.string.notes_share)))
                },
                Modifier.fillMaxWidth(), enabled = loaded && value.text.isNotBlank(),
            )
            MonoButton(stringResource(R.string.notes_delete), { dialog = EditorDialog.DELETE }, Modifier.fillMaxWidth())
        }
        EditorDialog.EXPORT -> MonoDialog({ dialog = EditorDialog.NONE }) {
            Text(stringResource(R.string.notes_export_title), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            val title = repository.titleOf(id)
            fun export(format: NoteFormat) {
                dialog = EditorDialog.NONE
                NoteTransfer.exportNote(context, host, title, value.text, format)
            }
            MonoButton(stringResource(R.string.notes_export_md), { export(NoteFormat.MARKDOWN) }, Modifier.fillMaxWidth(), inverted = true)
            MonoButton(stringResource(R.string.notes_export_txt), { export(NoteFormat.TEXT) }, Modifier.fillMaxWidth())
            MonoButton(stringResource(R.string.notes_export_html), { export(NoteFormat.HTML) }, Modifier.fillMaxWidth())
            MonoButton(stringResource(R.string.notes_export_pdf), { export(NoteFormat.PDF) }, Modifier.fillMaxWidth())
            MonoButton(stringResource(R.string.dialog_cancel), { dialog = EditorDialog.NONE }, Modifier.fillMaxWidth())
        }
        EditorDialog.LINK -> LinkDialog(
            seed = linkSeed,
            onConfirm = { label, url ->
                dialog = EditorDialog.NONE
                commit(MarkdownEditing.insertLink(linkSeed, url, label), false)
            },
            onDismiss = { dialog = EditorDialog.NONE },
        )
        EditorDialog.DELETE -> ConfirmDialog(
            title = stringResource(R.string.notes_delete),
            message = stringResource(R.string.notes_delete_message),
            confirmLabel = stringResource(R.string.notes_delete),
            onConfirm = { repository.delete(id); onBack() },
            onDismiss = { dialog = EditorDialog.NONE },
        )
    }
}

// ---- formatting toolbar ---------------------------------------------------------------------------------------------

@Composable
private fun FormatToolbar(
    enabled: Boolean,
    canUndo: Boolean, canRedo: Boolean,
    onUndo: () -> Unit, onRedo: () -> Unit,
    onBold: () -> Unit, onItalic: () -> Unit, onHeading: () -> Unit,
    onBullets: () -> Unit, onNumbered: () -> Unit, onTask: () -> Unit, onQuote: () -> Unit,
    onCode: () -> Unit, onLink: () -> Unit, onTag: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    // MATERIAL: a tonal rounded strip floating a little above the keyboard; MONO: plain, between two hairlines.
    val stripModifier = if (tokens.isMaterial) {
        Modifier.padding(horizontal = 8.dp, vertical = 4.dp).background(tokens.secondaryFill(scheme), MonoShape.container)
    } else Modifier
    Column(modifier.fillMaxWidth()) {
        if (!tokens.isMaterial) HairLine()
        Row(
            stripModifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolbarIcon(NoteIcons.Undo, stringResource(R.string.notes_undo), onUndo, enabled = enabled && canUndo)
            ToolbarIcon(NoteIcons.Redo, stringResource(R.string.notes_redo), onRedo, enabled = enabled && canRedo)
            ToolbarDivider()
            ToolbarText("B", stringResource(R.string.notes_fmt_bold), onBold, fontWeight = FontWeight.Bold, enabled = enabled)
            ToolbarText("I", stringResource(R.string.notes_fmt_italic), onItalic, fontStyle = FontStyle.Italic, enabled = enabled)
            ToolbarText("H", stringResource(R.string.notes_fmt_heading), onHeading, fontWeight = FontWeight.ExtraBold, enabled = enabled)
            ToolbarDivider()
            ToolbarText("•", stringResource(R.string.notes_fmt_bullets), onBullets, enabled = enabled)
            ToolbarText("1.", stringResource(R.string.notes_fmt_numbered), onNumbered, enabled = enabled)
            ToolbarText("[ ]", stringResource(R.string.notes_fmt_task), onTask, mono = true, enabled = enabled)
            ToolbarText(">", stringResource(R.string.notes_fmt_quote), onQuote, mono = true, enabled = enabled)
            ToolbarDivider()
            ToolbarText("</>", stringResource(R.string.notes_fmt_code), onCode, mono = true, enabled = enabled)
            ToolbarIcon(NoteIcons.Link, stringResource(R.string.notes_fmt_link), onLink, enabled = enabled)
            ToolbarText("#", stringResource(R.string.notes_fmt_tag), onTag, enabled = enabled)
        }
    }
}

private val ToolbarButtonSize = 44.dp

@Composable
private fun ToolbarText(
    label: String, description: String, onClick: () -> Unit,
    fontWeight: FontWeight = FontWeight.Medium, fontStyle: FontStyle = FontStyle.Normal, mono: Boolean = false,
    enabled: Boolean = true,
) {
    Box(
        Modifier.size(width = ToolbarButtonSize, height = ToolbarButtonSize)
            .clickable(enabled = enabled, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, color = MaterialTheme.colorScheme.onBackground.copy(alpha = if (enabled) 1f else 0.3f), fontSize = 16.sp, fontWeight = fontWeight, fontStyle = fontStyle,
            fontFamily = if (mono) FontFamily.Monospace else null,
        )
    }
}

@Composable
private fun ToolbarIcon(icon: ImageVector, description: String, onClick: () -> Unit, enabled: Boolean = true) {
    Box(
        Modifier.size(width = ToolbarButtonSize, height = ToolbarButtonSize)
            .clickable(enabled = enabled, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onBackground.copy(alpha = if (enabled) 1f else 0.3f), modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun ToolbarDivider() {
    Box(Modifier.padding(horizontal = 4.dp).size(width = 1.dp, height = 22.dp).background(MaterialTheme.colorScheme.outlineVariant))
}

// ---- find bar / link dialog -----------------------------------------------------------------------------------------

@Composable
private fun FindBar(
    query: String, onQuery: (String) -> Unit, count: Int, index: Int,
    onPrev: () -> Unit, onNext: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.weight(1f)) {
            MonoTextField(query, onQuery, stringResource(R.string.notes_find_hint), focusRequester = focus, onDone = onNext)
        }
        Text(
            if (query.isEmpty()) "" else if (count == 0) stringResource(R.string.notes_find_none) else stringResource(R.string.notes_find_count, index + 1, count),
            color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 1,
        )
        MonoButton("↑", onPrev, enabled = count > 0, horizontalPadding = 10.dp)
        MonoButton("↓", onNext, enabled = count > 0, horizontalPadding = 10.dp)
        MonoButton("✕", onClose, horizontalPadding = 10.dp)
    }
}

@Composable
private fun LinkDialog(seed: TextState, onConfirm: (label: String, url: String) -> Unit, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    // A copied web address is offered as the link target (read once, when the dialog opens).
    val clipboardUrl = remember {
        runCatching {
            context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
        }.getOrNull()?.takeIf(MarkdownEditing::looksLikeUrl).orEmpty()
    }
    val seedLabel = remember { if (seed.hasSelection) seed.selected else "" }
    var label by remember { mutableStateOf(seedLabel) }
    var url by remember { mutableStateOf(clipboardUrl) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val normalized = MarkdownEditing.normalizeUrl(url)
    MonoDialog(onDismiss) {
        Text(stringResource(R.string.notes_link_title), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        MonoTextField(label, { label = it }, stringResource(R.string.notes_link_text))
        MonoTextField(
            url, { url = it }, stringResource(R.string.notes_link_url), focusRequester = focus,
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
            onDone = { if (normalized.isNotEmpty()) onConfirm(label, normalized) },
        )
        if (clipboardUrl.isNotEmpty() && url == clipboardUrl) {
            Text(stringResource(R.string.notes_link_from_clipboard), color = scheme.onBackground.copy(alpha = 0.6f), fontSize = 12.sp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.dialog_cancel), onDismiss, Modifier.weight(1f))
            MonoButton(stringResource(R.string.notes_link_insert), { onConfirm(label, normalized) }, Modifier.weight(1f), inverted = true, enabled = normalized.isNotEmpty())
        }
    }
}

// ---- live styling -----------------------------------------------------------------------------------------------------

/** The styled text of the last text it was asked about (restyling a 50 kB note on every cursor move would be wasteful). */
private class HighlightCache(private val fg: Color, private val codeBackground: Color) {
    private var lastText: String? = null
    private var lastBase: AnnotatedString? = null

    fun styled(text: String): AnnotatedString {
        if (text == lastText) return lastBase!!
        return NoteTransformation.styled(text, fg, codeBackground).also { lastText = text; lastBase = it }
    }
}

/**
 * Styles the note while it is edited (bold, italic, headings in a larger size, code, links, tags, quotes, checked tasks)
 * and dims the Markdown marks. The text is never changed, so offsets map one to one ([OffsetMapping.Identity]) and the
 * caret behaves exactly as in plain text. Search matches are drawn as a background (the current one stronger).
 */
private class NoteTransformation(
    private val cache: HighlightCache,
    private val matchColor: Color,
    private val matches: List<Int>,
    private val matchLength: Int,
    private val currentMatch: Int,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val str = text.text
        val base = cache.styled(str)
        val result = if (matches.isEmpty() || matchLength == 0) base else AnnotatedString.Builder(base).apply {
            matches.forEachIndexed { i, at ->
                val end = (at + matchLength).coerceAtMost(str.length)
                if (at < end) addStyle(SpanStyle(background = matchColor.copy(alpha = if (i == currentMatch) 0.4f else 0.18f)), at, end)
            }
        }.toAnnotatedString()
        return TransformedText(result, OffsetMapping.Identity)
    }

    companion object {
        private fun headingSize(level: Int) = when (level) { 1 -> 24.sp; 2 -> 20.sp; 3 -> 18.sp; else -> 16.sp }

        fun styled(text: String, fg: Color, codeBackground: Color): AnnotatedString {
            val spans = MarkdownHighlight.spans(text)
            val builder = AnnotatedString.Builder(text)
            // Marks last, so their dim colour wins over the colour of whatever they sit in.
            val (marks, rest) = spans.partition { it.kind == HlSpan.Kind.MARKER }
            for (s in rest + marks) {
                if (s.start >= s.end || s.end > text.length) continue
                builder.addStyle(style(s, fg, codeBackground), s.start, s.end)
            }
            return builder.toAnnotatedString()
        }

        private fun style(s: HlSpan, fg: Color, codeBackground: Color): SpanStyle = when (s.kind) {
            HlSpan.Kind.MARKER -> SpanStyle(color = fg.copy(alpha = 0.38f))
            HlSpan.Kind.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
            HlSpan.Kind.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
            HlSpan.Kind.CODE -> SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)
            HlSpan.Kind.LINK -> SpanStyle(textDecoration = TextDecoration.Underline)
            HlSpan.Kind.HEADING -> SpanStyle(fontWeight = FontWeight.Bold, fontSize = headingSize(s.level))
            HlSpan.Kind.QUOTE -> SpanStyle(fontStyle = FontStyle.Italic, color = fg.copy(alpha = 0.8f))
            HlSpan.Kind.TAG -> SpanStyle(fontWeight = FontWeight.SemiBold, background = codeBackground)
            HlSpan.Kind.DONE -> SpanStyle(textDecoration = TextDecoration.LineThrough, color = fg.copy(alpha = 0.55f))
        }
    }
}

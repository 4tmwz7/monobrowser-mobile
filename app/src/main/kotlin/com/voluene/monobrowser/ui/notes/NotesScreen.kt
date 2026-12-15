package com.voluene.monobrowser.ui.notes

import com.voluene.monobrowser.ui.common.cutoutPadding
import com.voluene.monobrowser.ui.common.maxWidth

import android.content.Intent
import com.voluene.monobrowser.ui.common.PredictiveBackContainer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import com.voluene.monobrowser.ui.common.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.notes.NoteMeta
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.notes.NoteText
import androidx.compose.foundation.horizontalScroll
import com.voluene.monobrowser.ui.common.ConfirmDialog
import com.voluene.monobrowser.ui.common.HairLine
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.ScreenScaffold
import java.text.DateFormat
import java.util.Date

/**
 * Notes: a list of Markdown notes and an editor with an Edit / Preview toggle. [initialId] opens that note
 * straight away (an existing one, or a draft id). Edits are saved as you type; a note left blank is discarded. A new
 * [request] while the screen is open switches to its [initialId] (null = the list).
 */
@Composable
fun NotesScreen(
    repository: NotesRepository,
    initialId: String?,
    onOpenUrl: (String) -> Unit,
    onClose: () -> Unit,
    request: Int = 0,
) {
    var openId by remember { mutableStateOf(initialId) }
    var handled by remember { mutableStateOf(request) }
    fun leave(note: String) {
        repository.flush()
        repository.discardIfBlank(note)
    }
    LaunchedEffect(request) {
        if (request != handled) {
            handled = request
            openId?.takeIf { it != initialId }?.let(::leave)
            openId = initialId
        }
    }
    // Also when the screen is replaced (another widget, a shortcut) rather than left with Back.
    DisposableEffect(repository) {
        onDispose {
            repository.flush()
            openId?.let(repository::discardIfBlank)
        }
    }
    val id = openId
    // The list stays underneath the editor, so a predictive back gesture reveals it.
    NotesList(
        repository = repository,
        onOpen = { openId = it },
        onNew = { openId = repository.draftId() },
        onClose = onClose,
    )
    val back: () -> Unit = {
        id?.let(::leave)
        openId = null
    }
    com.voluene.monobrowser.ui.common.PushedPage(id, onBack = back) { shown ->
        NoteEditor(repository = repository, id = shown, onOpenUrl = onOpenUrl, onBack = back)
    }
}

@Composable
private fun NotesList(repository: NotesRepository, onOpen: (String) -> Unit, onNew: () -> Unit, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val all by repository.notes.collectAsState()
    var query by remember { mutableStateOf("") }
    var tag by remember { mutableStateOf<String?>(null) }
    val tags = remember(all) { NoteText.allTags(all) }
    // A tag that no note has any more is dropped from the filter.
    if (tag != null && tags.none { it.first == tag }) tag = null
    val notes = remember(all, tag, query) { NoteText.filter(all, tag, query) }
    ScreenScaffold(
        title = stringResource(R.string.notes_title),
        onClose = onClose,
        actions = { MonoButton(stringResource(R.string.notes_new), onNew, Modifier.padding(end = 8.dp), inverted = true) },
    ) {
        if (all.isNotEmpty()) {
            com.voluene.monobrowser.ui.common.MonoTextField(
                query, { query = it }, stringResource(R.string.notes_search),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        if (tags.isNotEmpty()) {
            // Tags (#word in a note): tap filters the list, tap again shows all.
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                tags.forEach { (name, count) ->
                    MonoButton("#$name ($count)", { tag = if (tag == name) null else name }, inverted = tag == name, horizontalPadding = 10.dp)
                }
            }
        }
        if (all.isEmpty()) {
            Text(stringResource(R.string.notes_empty), color = scheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.padding(20.dp))
        } else if (notes.isEmpty()) {
            Text(stringResource(R.string.notes_no_match), color = scheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.padding(20.dp))
        } else {
            LazyColumn(Modifier.fillMaxSize().navigationBarsPadding()) {
                items(notes, key = NoteMeta::id) { note ->
                    Column(Modifier.fillMaxWidth().clickable { onOpen(note.id) }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(
                            note.title.ifBlank { stringResource(R.string.notes_untitled) },
                            color = scheme.onBackground, fontWeight = FontWeight.Medium, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (note.preview.isNotBlank()) {
                            Text(note.preview, color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            (listOf(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(note.modified))) +
                                note.tags.take(5).map { "#$it" }).joinToString("  "),
                            color = scheme.onBackground.copy(alpha = 0.5f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    HairLine()
                }
            }
        }
    }
}

@Composable
private fun NoteEditor(repository: NotesRepository, id: String, onOpenUrl: (String) -> Unit, onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    var text by remember(id) { mutableStateOf(repository.read(id)) }
    var preview by remember(id) { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(id) { if (text.isBlank()) focus.requestFocus() }

    // Wide windows: the editor is a centred reading column, not a line across the monitor.
    val window = com.voluene.monobrowser.ui.common.rememberWindowClass()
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
            MonoButton(stringResource(if (preview) R.string.notes_edit else R.string.notes_preview), { preview = !preview }, inverted = preview)
        }
        HairLine()
        Box(Modifier.weight(1f).maxWidth(window.readingMaxWidthDp).verticalScroll(rememberScrollState()).padding(16.dp)) {
            if (preview) {
                MarkdownView(text, onLink = onOpenUrl)
            } else {
                BasicTextField(
                    value = text,
                    onValueChange = { text = it; repository.save(id, it) },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onBackground),
                    cursorBrush = SolidColor(scheme.onBackground),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    decorationBox = { inner ->
                        if (text.isEmpty()) Text(stringResource(R.string.notes_hint), color = scheme.onBackground.copy(alpha = 0.5f), fontSize = 16.sp)
                        inner()
                    },
                )
            }
        }
        HairLine()
        Row(Modifier.maxWidth(window.contentMaxWidthDp).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(
                stringResource(R.string.notes_share),
                {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                    context.startActivity(Intent.createChooser(send, context.getString(R.string.notes_share)))
                },
                Modifier.weight(1f), enabled = text.isNotBlank(),
            )
            MonoButton(stringResource(R.string.notes_delete), { confirmDelete = true }, Modifier.weight(1f))
        }
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.notes_delete),
            message = stringResource(R.string.notes_delete_message),
            confirmLabel = stringResource(R.string.notes_delete),
            onConfirm = { repository.delete(id); onBack() },
            onDismiss = { confirmDelete = false },
        )
    }
}

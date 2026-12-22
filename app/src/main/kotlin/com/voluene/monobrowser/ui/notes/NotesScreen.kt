package com.voluene.monobrowser.ui.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.ActivityHost
import com.voluene.monobrowser.notes.NoteMeta
import com.voluene.monobrowser.notes.NoteOrder
import com.voluene.monobrowser.notes.NoteSort
import com.voluene.monobrowser.notes.NoteText
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.ui.common.ChoiceDialog
import com.voluene.monobrowser.ui.common.HairLine
import com.voluene.monobrowser.ui.common.IconButton
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoDialog
import com.voluene.monobrowser.ui.common.MonoTextField
import com.voluene.monobrowser.ui.common.PushedPage
import com.voluene.monobrowser.ui.common.ScreenScaffold
import com.voluene.monobrowser.ui.common.motionItem
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.MonoShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Notes: a list of Markdown notes (search, tags, pinning, sorting, swipe to delete with Undo, export / import) and the
 * editor ([NoteEditor]). [initialId] opens that note straight away (an existing one, or a draft id). Edits are saved
 * as you type; a note left blank is discarded. A new [request] while the screen is open switches to its [initialId]
 * (null = the list). [currentPage] (title, URL) is the page the notes were opened from, so the editor can insert a
 * link to it; [host] is for the file pickers of export and import.
 */
@Composable
fun NotesScreen(
    repository: NotesRepository,
    initialId: String?,
    onOpenUrl: (String) -> Unit,
    onClose: () -> Unit,
    request: Int = 0,
    host: ActivityHost? = null,
    currentPage: Pair<String, String>? = null,
) {
    var openId by remember { mutableStateOf(initialId) }
    var handled by remember { mutableIntStateOf(request) }
    fun leave(note: String) {
        repository.flushAsync()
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
            repository.flushAsync()
            openId?.let(repository::discardIfBlank)
        }
    }
    val id = openId
    // The list stays underneath the editor, so a predictive back gesture reveals it.
    NotesList(
        repository = repository,
        host = host,
        onOpen = { openId = it },
        onNew = { openId = repository.draftId() },
        onClose = onClose,
    )
    val back: () -> Unit = {
        id?.let(::leave)
        openId = null
    }
    PushedPage(id, onBack = back) { shown ->
        NoteEditor(repository = repository, id = shown, host = host, currentPage = currentPage, onOpenUrl = onOpenUrl, onBack = back)
    }
}

/** A note just swiped away: what [NotesRepository.restore] needs to bring it back. */
private class DeletedNote(val id: String, val text: String, val modified: Long, val pinned: Boolean)

@Composable
private fun NotesList(repository: NotesRepository, host: ActivityHost?, onOpen: (String) -> Unit, onNew: () -> Unit, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by repository.notes.collectAsState()
    val prefs by repository.prefs.collectAsState()
    var query by remember { mutableStateOf("") }
    var tag by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var sortDialog by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf<DeletedNote?>(null) }
    val tags = remember(all) { NoteText.allTags(all) }
    // A tag that no note has any more is dropped from the filter.
    if (tag != null && tags.none { it.first == tag }) tag = null
    val ordered = remember(all, prefs) { NoteOrder.sorted(all, prefs.sort, prefs.pinned) }
    val notes = remember(ordered, tag, query) { NoteText.filter(ordered, tag, query) }
    // Rows glide when a note goes, comes back, is pinned or sorted; a search shows its hits at once.
    val listed = remember { arrayOf(query) }
    val glide = listed[0] == query
    androidx.compose.runtime.SideEffect { listed[0] = query }
    LaunchedEffect(undo) {
        if (undo != null) {
            delay(5_000)
            undo = null
        }
    }
    Box(Modifier.fillMaxSize()) {
        ScreenScaffold(
            title = stringResource(R.string.notes_title),
            onClose = onClose,
            actions = {
                MonoButton(stringResource(R.string.notes_new), onNew, Modifier.padding(end = 4.dp), inverted = true)
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Default.MoreVert, stringResource(R.string.notes_more), tint = scheme.onBackground)
                }
            },
        ) {
            if (all.isNotEmpty()) {
                MonoTextField(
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
                        Column(motionItem(glide)) {
                            NoteRow(
                                note = note,
                                pinned = prefs.isPinned(note.id),
                                onOpen = { onOpen(note.id) },
                                onTogglePin = { repository.setPinned(note.id, !prefs.isPinned(note.id)) },
                                onDelete = {
                                    val noteId = note.id
                                    val modified = note.modified
                                    val wasPinned = prefs.isPinned(noteId)
                                    val cached = repository.readCached(noteId)
                                    if (cached != null) {
                                        undo = DeletedNote(noteId, cached, modified, wasPinned)
                                        repository.delete(noteId)
                                    } else {
                                        val deletedText = repository.deleteForUndo(noteId)
                                        scope.launch {
                                            undo = DeletedNote(noteId, deletedText.await(), modified, wasPinned)
                                        }
                                    }
                                },
                            )
                            HairLine()
                        }
                    }
                }
            }
        }
        undo?.let { deleted ->
            UndoBar(
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp),
                onUndo = {
                    repository.restore(deleted.id, deleted.text, deleted.modified, deleted.pinned)
                    undo = null
                },
            )
        }
    }
    if (menu) MonoDialog({ menu = false }) {
        Text(stringResource(R.string.notes_title), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        MonoButton(stringResource(R.string.notes_sort), { menu = false; sortDialog = true }, Modifier.fillMaxWidth())
        MonoButton(
            stringResource(R.string.notes_export_all),
            { menu = false; NoteTransfer.exportAll(context, host, repository) },
            Modifier.fillMaxWidth(), enabled = all.isNotEmpty(),
        )
        MonoButton(
            stringResource(R.string.notes_import),
            { menu = false; NoteTransfer.import(context, host, repository) },
            Modifier.fillMaxWidth(),
        )
    }
    if (sortDialog) ChoiceDialog(
        title = stringResource(R.string.notes_sort),
        options = listOf(
            NoteSort.MODIFIED to stringResource(R.string.notes_sort_modified),
            NoteSort.CREATED to stringResource(R.string.notes_sort_created),
            NoteSort.NAME to stringResource(R.string.notes_sort_name),
        ),
        selected = prefs.sort,
        onSelect = repository::setSort,
        onDismiss = { sortDialog = false },
    )
}

@Composable
private fun NoteRow(note: NoteMeta, pinned: Boolean, onOpen: () -> Unit, onTogglePin: () -> Unit, onDelete: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    // Not rememberSwipeToDismissBoxState: that one is saveable, and a lazy list restores it by item key, so a note
    // brought back with Undo would come back "swiped away" and be deleted again.
    val threshold = SwipeToDismissBoxDefaults.positionalThreshold
    val state = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold) }
    val onDeleteNow by rememberUpdatedState(onDelete)
    // A swipe that comes to rest at either end deletes the note (the list then drops the row).
    LaunchedEffect(state.settledValue) {
        if (state.settledValue != SwipeToDismissBoxValue.Settled) onDeleteNow()
    }
    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            // The row slides away from a "Delete" strip on the side it moves from.
            val fromStart = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            Box(
                Modifier.fillMaxSize().background(tokens.secondaryFill(scheme)).padding(horizontal = 20.dp),
                contentAlignment = if (fromStart) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Text(stringResource(R.string.notes_delete_short), color = scheme.onBackground, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            }
        },
    ) {
        Row(
            Modifier.fillMaxWidth().background(scheme.background).clickable(onClick = onOpen).padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(
                    note.title.ifBlank { stringResource(R.string.notes_untitled) },
                    color = scheme.onBackground, fontWeight = FontWeight.Medium, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (note.preview.isNotBlank()) {
                    Text(note.preview, color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val config = LocalConfiguration.current
                val metaLine = remember(note.modified, note.tags, config) {
                    val formatted = sharedNoteDateFormat().format(Date(note.modified))
                    if (note.tags.isEmpty()) formatted
                    else (listOf(formatted) + note.tags.take(5).map { "#$it" }).joinToString("  ")
                }
                Text(
                    metaLine,
                    color = scheme.onBackground.copy(alpha = 0.5f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onTogglePin) {
                Icon(
                    NoteIcons.Pin,
                    stringResource(if (pinned) R.string.notes_unpin else R.string.notes_pin),
                    tint = scheme.onBackground.copy(alpha = if (pinned) 0.9f else 0.25f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun UndoBar(modifier: Modifier, onUndo: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = MonoShape.medium
    Row(
        modifier.fillMaxWidth().background(scheme.onBackground, shape).padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.notes_deleted), color = scheme.background, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Box(Modifier.clickable(onClick = onUndo).padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(stringResource(R.string.notes_undo), color = scheme.background, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
    }
}

private var cachedNoteDateFormat: Pair<java.util.Locale, DateFormat>? = null

private fun sharedNoteDateFormat(): DateFormat {
    val locale = java.util.Locale.getDefault()
    val cached = cachedNoteDateFormat
    if (cached != null && cached.first == locale) return cached.second
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).also {
        cachedNoteDateFormat = locale to it
    }
}

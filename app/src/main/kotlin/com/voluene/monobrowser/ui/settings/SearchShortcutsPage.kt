package com.voluene.monobrowser.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.search.SearchShortcut
import com.voluene.monobrowser.search.SearchShortcuts
import com.voluene.monobrowser.ui.common.ConfirmDialog
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoDialog
import com.voluene.monobrowser.ui.common.MonoTextField

/** Settings → General → Search shortcuts: add, edit and delete the address bar's keywords. */
@Composable
internal fun SearchShortcutsPage(manager: TabManager, onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val settings by manager.settings.collectAsState()
    val shortcuts = SearchShortcuts.effective(settings.searchShortcuts)
    // The entry being edited; a blank keyword = a new one.
    var editing by remember { mutableStateOf<SearchShortcut?>(null) }
    var confirmRestore by remember { mutableStateOf(false) }
    fun edit(transform: (List<SearchShortcut>) -> List<SearchShortcut>) = manager.updateSettings {
        it.copy(searchShortcuts = SearchShortcuts.stored(transform(SearchShortcuts.effective(it.searchShortcuts))))
    }

    SubPage(stringResource(R.string.search_shortcuts), onBack) {
        Text(stringResource(R.string.search_shortcuts_help), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.padding(16.dp))
        MonoButton(
            stringResource(R.string.search_shortcuts_add), { editing = SearchShortcut() },
            Modifier.padding(horizontal = 16.dp).fillMaxWidth(), enabled = shortcuts.size < SearchShortcuts.MAX,
        )
        shortcuts.forEach { shortcut ->
            SettingRow("${shortcut.keyword}  ·  ${shortcut.label}", shortcut.url, onClick = { editing = shortcut })
        }
        if (shortcuts.isEmpty()) {
            Text(stringResource(R.string.search_shortcuts_empty), color = scheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.padding(16.dp))
        }
        if (settings.searchShortcuts != null) {
            MonoButton(stringResource(R.string.search_shortcuts_restore), { confirmRestore = true }, Modifier.padding(16.dp).fillMaxWidth())
        }
    }

    editing?.let { shortcut ->
        val previous = shortcut.keyword.ifEmpty { null }
        ShortcutDialog(
            shortcut, shortcuts,
            onSave = { edited -> edit { SearchShortcuts.save(it, previous, edited) } },
            onDelete = previous?.let { keyword -> { edit { SearchShortcuts.remove(it, keyword) } } },
            onDismiss = { editing = null },
        )
    }
    if (confirmRestore) {
        ConfirmDialog(
            stringResource(R.string.search_shortcuts_restore), stringResource(R.string.search_shortcuts_restore_message),
            stringResource(R.string.search_shortcuts_restore_confirm),
            onConfirm = { manager.updateSettings { it.copy(searchShortcuts = null) } }, onDismiss = { confirmRestore = false },
        )
    }
}

@Composable
private fun ShortcutDialog(
    shortcut: SearchShortcut,
    all: List<SearchShortcut>,
    onSave: (SearchShortcut) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var keyword by remember { mutableStateOf(shortcut.keyword) }
    var name by remember { mutableStateOf(shortcut.name) }
    var url by remember { mutableStateOf(shortcut.url) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (onDelete == null) focus.requestFocus() }
    val taken = SearchShortcuts.isTaken(all, keyword, shortcut.keyword.ifEmpty { null })
    val error = when {
        taken -> R.string.search_shortcuts_error_taken
        keyword.isNotBlank() && !SearchShortcuts.isValidKeyword(keyword) -> R.string.search_shortcuts_error_keyword
        url.isNotBlank() && !SearchShortcuts.isValidTemplate(url) -> R.string.search_shortcuts_error_url
        else -> null
    }
    val valid = !taken && SearchShortcuts.isValidKeyword(keyword) && SearchShortcuts.isValidTemplate(url)
    fun save() {
        if (!valid) return
        onSave(SearchShortcut(keyword, url, name))
        onDismiss()
    }
    MonoDialog(onDismiss) {
        Text(
            stringResource(if (onDelete == null) R.string.search_shortcuts_add else R.string.search_shortcuts_edit),
            color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold,
        )
        MonoTextField(keyword, { keyword = it }, stringResource(R.string.search_shortcuts_keyword), imeAction = ImeAction.Next, keyboardType = KeyboardType.Uri, focusRequester = focus)
        MonoTextField(name, { name = it }, stringResource(R.string.search_shortcuts_name), imeAction = ImeAction.Next)
        MonoTextField(url, { url = it }, stringResource(R.string.search_shortcuts_url), keyboardType = KeyboardType.Uri, onDone = ::save)
        if (error != null) Text(stringResource(error), color = scheme.error, fontSize = 13.sp)
        if (onDelete != null) {
            MonoButton(stringResource(R.string.search_shortcuts_delete), { onDelete(); onDismiss() }, Modifier.fillMaxWidth())
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.dialog_cancel), onDismiss, Modifier.weight(1f))
            MonoButton(stringResource(R.string.dialog_ok), ::save, Modifier.weight(1f), inverted = true, enabled = valid)
        }
    }
}

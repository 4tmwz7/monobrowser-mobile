package com.voluene.monobrowser.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.settings.SettingsCodec
import com.voluene.monobrowser.ui.common.ConfirmDialog
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoCheckbox
import com.voluene.monobrowser.ui.common.MonoSwitch
import com.voluene.monobrowser.ui.common.TextInputDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A plain monospace text editor filling the page (pasted userscripts, the user's adblock rules). */
@Composable
private fun PlainTextEditor(text: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier.border(1.dp, scheme.outline, RectangleShape).padding(10.dp)) {
        BasicTextField(
            value = text,
            onValueChange = onChange,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onBackground, fontFamily = FontFamily.Monospace, fontSize = 13.sp),
            cursorBrush = SolidColor(scheme.onBackground),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
            modifier = Modifier.fillMaxSize(),
            decorationBox = { inner ->
                if (text.isEmpty()) Text(hint, color = scheme.onBackground.copy(alpha = 0.5f), fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                inner()
            },
        )
    }
}

// ---- userscripts ----

/** Settings → Pages → Userscripts: list with switches, add from a file or by pasting, run in private tabs. */
@Composable
internal fun UserscriptsPage(manager: TabManager, onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val scripts by manager.userscripts.scripts.collectAsState()
    val settings by manager.settings.collectAsState()
    var pasting by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    SubPage(stringResource(R.string.userscripts), onBack) {
        Text(stringResource(R.string.userscripts_hint), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.padding(16.dp))
        Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.userscripts_add_file), {
                manager.host?.openDocument(arrayOf("application/javascript", "text/javascript", "application/x-javascript", "text/plain", "application/octet-stream")) { uri ->
                    uri?.let(manager::addUserscriptFrom)
                }
            }, Modifier.weight(1f), inverted = true)
            MonoButton(stringResource(R.string.userscripts_add_paste), { pasting = true }, Modifier.weight(1f))
        }
        Box(Modifier.height(12.dp))
        SwitchRow(stringResource(R.string.userscripts_private), stringResource(R.string.userscripts_private_hint), settings.userscriptsInPrivate) { v ->
            manager.updateSettings { it.copy(userscriptsInPrivate = v) }
        }
        if (scripts.isEmpty()) {
            Text(stringResource(R.string.userscripts_empty), color = scheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.padding(16.dp))
        }
        scripts.forEach { script ->
            val meta = script.meta
            val patterns = (meta.matches + meta.includes).take(3).joinToString("  ")
            val notes = listOfNotNull(
                patterns.takeIf { it.isNotBlank() },
                meta.unsupportedGrants.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.userscripts_unsupported, it.joinToString(", ")) },
            ).joinToString("\n")
            SettingRow(listOf(meta.name, meta.version).filter { it.isNotBlank() }.joinToString(" "), notes.ifBlank { null }, onClick = { manager.setUserscriptEnabled(script.id, !script.enabled) }) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MonoSwitch(script.enabled, { manager.setUserscriptEnabled(script.id, it) })
                    MonoButton(stringResource(R.string.settings_remove), { removing = script.id })
                }
            }
        }
    }
    if (pasting) UserscriptPasteOverlay(onAdd = { if (manager.addUserscript(it)) pasting = false }, onClose = { pasting = false })
    removing?.let { id ->
        ConfirmDialog(
            stringResource(R.string.userscripts_remove), scripts.firstOrNull { it.id == id }?.meta?.name.orEmpty(), stringResource(R.string.settings_remove),
            onConfirm = { manager.removeUserscript(id) }, onDismiss = { removing = null },
        )
    }
}

@Composable
private fun UserscriptPasteOverlay(onAdd: (String) -> Unit, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    com.voluene.monobrowser.ui.common.PredictiveBackContainer(onBack = onClose) {
        com.voluene.monobrowser.ui.common.ScreenScaffold(stringResource(R.string.userscripts_add_paste), onClose) {
            Column(Modifier.weight(1f).fillMaxWidth().imePadding().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PlainTextEditor(text, { text = it.take(com.voluene.monobrowser.userscripts.UserscriptParser.MAX_SOURCE_CHARS) }, stringResource(R.string.userscripts_paste_hint), Modifier.weight(1f).fillMaxWidth())
                MonoButton(stringResource(R.string.userscripts_add), { onAdd(text) }, Modifier.fillMaxWidth(), inverted = true, enabled = text.isNotBlank())
            }
        }
    }
}

// ---- custom filter lists and the user's own rules ----

/** Settings → Privacy → Custom filter lists: https list URLs (same updates as the built-in lists) and "My rules". */
@Composable
internal fun FilterListsPage(manager: TabManager, onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val settings by manager.settings.collectAsState()
    val status by manager.adBlocker.listsStatus.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var rules by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val text = withContext(Dispatchers.IO) { manager.adBlocker.readUserRules() }
        rules = text
        saved = text
    }
    SubPage(stringResource(R.string.adblock_custom), onBack) {
        Text(stringResource(R.string.adblock_custom_hint), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.padding(16.dp))
        MonoButton(
            stringResource(R.string.adblock_custom_add), { adding = true }, Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
            enabled = settings.customFilterLists.size < com.voluene.monobrowser.settings.AppSettings.MAX_FILTER_LISTS,
        )
        Box(Modifier.height(12.dp))
        if (settings.customFilterLists.isEmpty()) {
            Text(stringResource(R.string.adblock_custom_empty), color = scheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.padding(16.dp))
        }
        settings.customFilterLists.forEach { url ->
            val failed = url in status.customFailed
            SettingRow(url, if (failed) stringResource(R.string.adblock_custom_failed) else null, onClick = null) {
                MonoButton(stringResource(R.string.settings_remove), { manager.updateSettings { s -> s.copy(customFilterLists = s.customFilterLists - url) } })
            }
        }
        Section(stringResource(R.string.adblock_rules))
        Text(stringResource(R.string.adblock_rules_hint), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.padding(16.dp))
        val current = rules
        if (current != null) {
            PlainTextEditor(
                current, { rules = it.take(com.voluene.monobrowser.adblock.FilterListManager.MAX_USER_RULES_CHARS) },
                stringResource(R.string.adblock_rules_placeholder), Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(220.dp),
            )
            MonoButton(
                stringResource(R.string.adblock_rules_save),
                {
                    val text = current
                    saved = text
                    manager.saveUserRules(text)
                },
                Modifier.padding(16.dp).fillMaxWidth(), inverted = true, enabled = current != saved,
            )
        }
    }
    if (adding) {
        TextInputDialog(
            stringResource(R.string.adblock_custom_add), "https://", stringResource(R.string.adblock_custom_placeholder), stringResource(R.string.dialog_ok),
            { url -> manager.updateSettings { s -> s.copy(customFilterLists = (s.customFilterLists + url.trim()).distinct()) } }, { adding = false },
            validate = SettingsCodec::isValidFilterListUrl, keyboardType = KeyboardType.Uri,
        )
    }
}

// ---- backup ----

/** Settings → Sync and backup → Backup: export to a file / import from one (merge or replace). */
@Composable
internal fun BackupPage(manager: TabManager, onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val busy by manager.backupBusy.collectAsState()
    var includeHistory by remember { mutableStateOf(true) }
    var importing by remember { mutableStateOf<android.net.Uri?>(null) }
    SubPage(stringResource(R.string.backup), onBack) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.backup_text), color = scheme.onBackground, fontSize = 14.sp, lineHeight = 20.sp)
            MonoCheckbox(includeHistory, stringResource(R.string.backup_include_history), { includeHistory = it })
            MonoButton(stringResource(R.string.backup_export), {
                val name = "monobrowser-backup-" + java.time.LocalDate.now() + ".json"
                manager.host?.createDocument(name, "application/json") { uri -> uri?.let { manager.exportBackup(it, includeHistory) } }
            }, Modifier.fillMaxWidth(), inverted = true, enabled = !busy)
            MonoButton(stringResource(R.string.backup_import), {
                manager.host?.openDocument(arrayOf("application/json", "text/plain", "application/octet-stream")) { uri -> importing = uri }
            }, Modifier.fillMaxWidth(), enabled = !busy)
            Text(stringResource(R.string.backup_note), color = scheme.onBackground.copy(alpha = 0.65f), fontSize = 12.sp, lineHeight = 17.sp)
            if (busy) Text(stringResource(R.string.backup_working), color = scheme.onBackground.copy(alpha = 0.65f), fontSize = 13.sp)
        }
    }
    importing?.let { uri ->
        com.voluene.monobrowser.ui.common.MonoDialog({ importing = null }) {
            Text(stringResource(R.string.backup_import), color = scheme.onBackground, fontSize = 18.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Text(stringResource(R.string.backup_import_how), color = scheme.onBackground, fontSize = 14.sp, lineHeight = 20.sp)
            MonoButton(stringResource(R.string.backup_merge), { importing = null; manager.importBackup(uri, replace = false) }, Modifier.fillMaxWidth(), inverted = true)
            MonoButton(stringResource(R.string.backup_replace), { importing = null; manager.importBackup(uri, replace = true) }, Modifier.fillMaxWidth())
            MonoButton(stringResource(R.string.dialog_cancel), { importing = null }, Modifier.fillMaxWidth())
        }
    }
}

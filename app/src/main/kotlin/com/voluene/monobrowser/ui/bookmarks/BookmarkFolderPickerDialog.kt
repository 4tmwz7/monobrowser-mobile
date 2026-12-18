package com.voluene.monobrowser.ui.bookmarks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.data.BookmarkData
import com.voluene.monobrowser.data.BookmarkOps
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoDialog
import com.voluene.monobrowser.ui.common.TextInputDialog

/**
 * "Save to folder": top level, the folders (the one picked last first) and "New folder...". The list scrolls inside
 * [MonoDialog] itself (a plain Column, never a LazyColumn).
 */
@Composable
fun BookmarkFolderPickerDialog(
    data: BookmarkData,
    lastFolder: Long?,
    onPick: (Long?) -> Unit,
    onNewFolder: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var naming by rememberSaveable { mutableStateOf(false) }
    if (naming) {
        TextInputDialog(
            stringResource(R.string.bookmarks_new_folder), "", stringResource(R.string.bookmarks_folder_name),
            stringResource(R.string.dialog_ok), onNewFolder, { naming = false },
        )
        return
    }
    val choices = remember(data, lastFolder) { BookmarkOps.folderChoicesLastFirst(data, lastFolder) }
    MonoDialog(onDismiss) {
        Text(stringResource(R.string.bookmark_save_to_folder), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // The folder picked last comes first, above the top level: filing several pages in a row is one tap each.
            val last = choices.firstOrNull()?.takeIf { it.first.id == lastFolder }
            last?.let { (f, label) -> MonoButton(label, { onPick(f.id) }, Modifier.fillMaxWidth()) }
            MonoButton(stringResource(R.string.bookmarks_top_level), { onPick(null) }, Modifier.fillMaxWidth())
            choices.forEach { (f, label) -> if (f.id != last?.first?.id) MonoButton(label, { onPick(f.id) }, Modifier.fillMaxWidth()) }
            MonoButton(stringResource(R.string.bookmark_new_folder_ellipsis), { naming = true }, Modifier.fillMaxWidth())
        }
        MonoButton(stringResource(R.string.dialog_cancel), onDismiss, Modifier.fillMaxWidth(), inverted = true)
    }
}

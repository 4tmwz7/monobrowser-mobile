package com.voluene.monobrowser.ui.reader

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import com.voluene.monobrowser.ui.common.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.reader.SavedArticleInfo
import com.voluene.monobrowser.ui.browser.BrowserMenu
import com.voluene.monobrowser.ui.browser.MenuEntry
import com.voluene.monobrowser.ui.common.HairLine
import com.voluene.monobrowser.ui.common.ScreenScaffold
import com.voluene.monobrowser.ui.common.motionItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** What the menu of a list entry can do with it. */
class SavedPageActions(
    val open: (SavedArticleInfo) -> Unit,
    val openReader: (SavedArticleInfo) -> Unit,
    val openLive: (SavedArticleInfo) -> Unit,
    val saveCopy: (SavedArticleInfo) -> Unit,
    val deleteCopy: (SavedArticleInfo) -> Unit,
    val remove: (SavedArticleInfo) -> Unit,
)

/** Saved articles and pages; they open offline. */
@Composable
fun ReadingListScreen(items: List<SavedArticleInfo>, actions: SavedPageActions, onClose: () -> Unit) {
    val fg = MaterialTheme.colorScheme.onBackground
    val context = LocalContext.current
    var menuFor by remember { mutableStateOf<String?>(null) }
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    Box {
        ScreenScaffold(stringResource(R.string.reading_list), onClose) {
            if (items.isEmpty()) {
                Text(stringResource(R.string.reading_empty), color = fg.copy(alpha = 0.7f), fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(20.dp))
                return@ScreenScaffold
            }
            val total = items.sumOf { it.offlineBytes }
            if (total > 0) {
                Text(stringResource(R.string.offline_total_size, size(total)), color = fg.copy(alpha = 0.6f), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                HairLine()
            }
            val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())
            LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) {
                items(items, key = { it.id }) { item ->
                    Column(motionItem()) {
                        Row(Modifier.fillMaxWidth().clickable { actions.open(item) }.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(item.title.ifBlank { item.url }, color = fg, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val minutes = if (item.hasText) stringResource(R.string.reader_minutes, item.minutes) else ""
                                Text(
                                    listOf(item.site, minutes, dates.format(Instant.ofEpochMilli(item.savedAt)))
                                        .filter { it.isNotBlank() }.joinToString("  \u00b7  "),
                                    color = fg.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                                )
                                if (item.hasCopy) {
                                    Text(stringResource(R.string.offline_copy_size, size(item.offlineBytes)), color = fg.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            IconButton(onClick = { menuFor = item.id }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.offline_item_options), tint = fg) }
                        }
                        HairLine()
                    }
                }
            }
        }
        // Looked up again on every change: an entry removed meanwhile closes its menu.
        items.firstOrNull { it.id == menuFor }?.let { item ->
            BrowserMenu(
                buildList {
                    if (item.hasCopy && item.hasText) add(MenuEntry(R.string.offline_open_reader) { actions.openReader(item) })
                    add(MenuEntry(R.string.offline_load_live) { actions.openLive(item) })
                    add(MenuEntry(if (item.hasCopy) R.string.offline_update else R.string.offline_save) { actions.saveCopy(item) })
                    // Without text the copy is all the entry has to show offline: then only the whole entry goes.
                    if (item.hasCopy && item.hasText) add(MenuEntry(R.string.offline_delete_copy) { actions.deleteCopy(item) })
                    add(MenuEntry(R.string.reading_remove) { actions.remove(item) })
                },
                onDismiss = { menuFor = null },
                header = item.title.ifBlank { item.url },
            )
        }
    }
}

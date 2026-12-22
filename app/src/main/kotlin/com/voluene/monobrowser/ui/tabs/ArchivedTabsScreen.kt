package com.voluene.monobrowser.ui.tabs

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.data.ArchivedTab
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.ui.common.ConfirmDialog
import com.voluene.monobrowser.ui.common.HairLine
import com.voluene.monobrowser.ui.common.IconButton
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.ScreenScaffold
import com.voluene.monobrowser.ui.common.motionItem
import com.voluene.monobrowser.ui.common.SiteMonogram
import com.voluene.monobrowser.ui.common.handCursor
import com.voluene.monobrowser.ui.start.StartIcons
import com.voluene.monobrowser.ui.start.rememberFavicon
import com.voluene.monobrowser.util.UrlUtils
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val GreyScale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** The archived tabs: tap opens one again, a swipe (or the X) deletes it, "Delete all" empties the list. */
@Composable
fun ArchivedTabsScreen(
    entries: List<ArchivedTab>,
    icons: StartIcons,
    onRestore: (ArchivedTab) -> Unit,
    onDelete: (ArchivedTab) -> Unit,
    onDeleteAll: () -> Unit,
    onClose: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var confirmAll by remember { mutableStateOf(false) }
    val date = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault()) }
    ScreenScaffold(
        stringResource(R.string.archive_title), onClose,
        actions = { if (entries.isNotEmpty()) MonoButton(stringResource(R.string.archive_delete_all), { confirmAll = true }) },
    ) {
        if (entries.isEmpty()) {
            Text(stringResource(R.string.archive_empty), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 14.sp, modifier = Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.fillMaxSize().navigationBarsPadding()) {
            // One entry per address (TabArchive.add), so the address is the key.
            items(entries, key = { it.url }) { entry ->
                Column(motionItem(fadeOut = false)) {
                    SwipeToClose(onClose = { onDelete(entry) }, label = stringResource(R.string.archive_delete)) {
                        Row(
                            Modifier.fillMaxWidth().background(scheme.background).clickable { onRestore(entry) }.handCursor()
                                .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ArchivedIcon(entry.url, icons)
                            Column(Modifier.weight(1f)) {
                                val short = UrlUtils.shortUrlLabel(entry.url)
                                Text(entry.title.ifBlank { short }, color = scheme.onBackground, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(short, color = scheme.onBackground.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    stringResource(R.string.archive_when, date.format(Instant.ofEpochMilli(entry.archivedAt))),
                                    color = scheme.onBackground.copy(alpha = 0.55f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { onDelete(entry) }) {
                                Icon(Icons.Default.Close, stringResource(R.string.archive_delete), tint = scheme.onBackground)
                            }
                        }
                    }
                    HairLine()
                }
            }
        }
    }
    if (confirmAll) {
        ConfirmDialog(
            stringResource(R.string.archive_delete_all_title), stringResource(R.string.archive_delete_all_text),
            stringResource(R.string.archive_delete_all), onDeleteAll,
        ) { confirmAll = false }
    }
}

/** The stored icon of the page's site, else its monogram. */
@Composable
private fun ArchivedIcon(url: String, icons: StartIcons) {
    val host = TopSites.hostKey(url)
    val icon = if (host != null && icons.show) rememberFavicon(icons.store, host) else null
    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        if (icon != null) {
            Image(icon, null, contentScale = ContentScale.Fit, colorFilter = if (icons.grayscale) GreyScale else null, modifier = Modifier.size(24.dp))
        } else {
            SiteMonogram(url)
        }
    }
}

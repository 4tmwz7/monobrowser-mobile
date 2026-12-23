package com.voluene.monobrowser.ui.downloads

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.download.DownloadItem
import com.voluene.monobrowser.download.DownloadRepository
import com.voluene.monobrowser.download.DownloadStatus
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.ScreenScaffold
import com.voluene.monobrowser.ui.common.motionItem
import com.voluene.monobrowser.ui.update.UpdateDownloadEntry
import com.voluene.monobrowser.update.UpdateManager
import com.voluene.monobrowser.update.UpdatePhase
import com.voluene.monobrowser.ui.theme.accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DownloadsScreen(downloads: DownloadRepository, updater: UpdateManager, onOpenUrl: (String) -> Unit, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<DownloadItem>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var glide by remember { mutableStateOf(false) } // not on the first load

    // The system DownloadManager has no change callback for progress; poll only while a download is active.
    LaunchedEffect(refresh) {
        while (true) {
            val list = withContext(Dispatchers.IO) { runCatching { downloads.items() }.getOrDefault(emptyList()) }
            glide = items != null
            items = list
            if (list.none { it.isActive }) break
            delay(if (list.any { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.PENDING }) 1_000L else 5_000L)
        }
    }

    fun act(block: () -> Unit) = scope.launch {
        withContext(Dispatchers.IO) { block() }
        refresh++
    }

    val update by updater.status.collectAsState()
    val updateListed = update.release != null && update.phase in setOf(
        UpdatePhase.NEEDS_PERMISSION, UpdatePhase.DOWNLOADING, UpdatePhase.VERIFYING, UpdatePhase.INSTALLING, UpdatePhase.FAILED,
    )
    ScreenScaffold(
        title = stringResource(R.string.downloads_title),
        onClose = onClose,
        actions = {
            MonoButton(
                stringResource(R.string.downloads_clear_finished), { act { downloads.forgetFinished() } },
                Modifier.padding(end = 8.dp), enabled = items.orEmpty().any { !it.isActive },
            )
        },
    ) {
        if (items != null && items.orEmpty().isEmpty() && !updateListed) {
            Text(stringResource(R.string.downloads_empty), color = scheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) {
            item(key = "update") { UpdateDownloadEntry(updater, onOpenUrl) }
            items(items.orEmpty(), key = { it.id }) { item ->
                Column(motionItem(glide)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.title, color = scheme.onBackground, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(statusText(item), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 12.sp)
                        if (item.isActive) {
                            Box(Modifier.fillMaxWidth().height(4.dp).border(1.dp, scheme.outline, RectangleShape)) {
                                val fraction = if (item.percent >= 0) item.percent / 100f else 0f
                                Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(accent.fill))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            when {
                                item.isActive -> {
                                    if (item.canPause) MonoButton(stringResource(R.string.download_pause), { act { downloads.pause(item.id) } })
                                    if (item.canResume) MonoButton(stringResource(R.string.download_resume), {
                                        act {
                                            downloads.resume(item.id)
                                            // After it: the service ends when it finds nothing to follow.
                                            com.voluene.monobrowser.download.DownloadProgressService.start(context, own = true)
                                        }
                                    }, inverted = true)
                                    MonoButton(stringResource(R.string.download_cancel), { act { downloads.cancel(item.id) } })
                                }
                                item.status == DownloadStatus.DONE -> {
                                    MonoButton(stringResource(R.string.download_open), {
                                        val intent = downloads.viewIntent(item.id)
                                        try {
                                            if (intent == null) throw ActivityNotFoundException()
                                            context.startActivity(intent)
                                        } catch (_: ActivityNotFoundException) {
                                            Toast.makeText(context, R.string.download_open_failed, Toast.LENGTH_SHORT).show()
                                        }
                                    }, inverted = true)
                                    MonoButton(stringResource(R.string.download_share), {
                                        scope.launch {
                                            val title = context.getString(R.string.download_share)
                                            val intent = withContext(Dispatchers.IO) { runCatching { downloads.shareIntent(item.id, title) }.getOrNull() }
                                            try {
                                                if (intent == null) throw ActivityNotFoundException()
                                                context.startActivity(intent)
                                            } catch (_: ActivityNotFoundException) {
                                                Toast.makeText(context, R.string.download_open_failed, Toast.LENGTH_SHORT).show()
                                            } catch (_: SecurityException) {
                                                Toast.makeText(context, R.string.download_open_failed, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    })
                                    MonoButton(stringResource(R.string.download_remove), { act { downloads.forget(item.id) } })
                                }
                                else -> {
                                    if (item.canResume) MonoButton(stringResource(R.string.download_retry), {
                                        act {
                                            downloads.resume(item.id)
                                            // After it: the service ends when it finds nothing to follow.
                                            com.voluene.monobrowser.download.DownloadProgressService.start(context, own = true)
                                        }
                                    }, inverted = true)
                                    MonoButton(stringResource(R.string.download_remove), { act { downloads.forget(item.id) } })
                                }
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outlineVariant))
                }
            }
        }
    }
}

@Composable
private fun statusText(item: DownloadItem): String = when (item.status) {
    DownloadStatus.PENDING -> stringResource(R.string.download_status_pending)
    DownloadStatus.RUNNING -> if (item.percent >= 0) stringResource(R.string.download_status_running, item.percent) else stringResource(R.string.download_status_running_unknown)
    DownloadStatus.PAUSED -> stringResource(R.string.download_status_paused) + if (item.percent >= 0) "  \u00b7  ${item.percent}%" else ""
    DownloadStatus.DONE -> stringResource(R.string.download_status_done)
    DownloadStatus.FAILED -> stringResource(R.string.download_status_failed)
}

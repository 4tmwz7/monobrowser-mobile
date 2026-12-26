package com.voluene.monobrowser.pdf

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.voluene.monobrowser.R
import com.voluene.monobrowser.ui.browser.MenuIcons
import com.voluene.monobrowser.ui.common.IconButton
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.TextInputDialog
import com.voluene.monobrowser.ui.common.sideSafe

sealed interface PdfState {
    data object Loading : PdfState
    class Ready(val pages: PdfPages) : PdfState
    /** Needs a password; [wrong]: the one just given does not fit. */
    class Locked(val wrong: Boolean) : PdfState
    data object Broken : PdfState
}

@Composable
fun PdfScreen(
    title: String, state: PdfState, onPassword: (String) -> Unit, onShare: () -> Unit, onOpenElsewhere: () -> Unit, onClose: () -> Unit,
    onRetry: () -> Unit = {},
    /** The system can open encrypted files with a password (Android 15+). */
    passwords: Boolean = android.os.Build.VERSION.SDK_INT >= 35,
) {
    val scheme = MaterialTheme.colorScheme
    var page by remember { mutableIntStateOf(0) }
    var count by remember { mutableIntStateOf(0) }
    var view by remember { mutableStateOf<PdfView?>(null) }
    var asking by remember { mutableStateOf(false) }
    val side = WindowInsets.sideSafe
    Column(Modifier.fillMaxSize().background(scheme.background).statusBarsPadding()) {
        Row(
            Modifier.windowInsetsPadding(side).fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title, color = scheme.onBackground, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f),
            )
            if (state is PdfState.Ready && count > 0) {
                Box(
                    Modifier.heightIn(min = 48.dp).clickable(enabled = count > 1, onClickLabel = stringResource(R.string.pdf_go_to_page)) { asking = true }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("${page + 1} / $count", color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp) }
            }
            IconButton(onClick = onOpenElsewhere) { Icon(MenuIcons.OpenElsewhere, stringResource(R.string.pdf_open_elsewhere), tint = scheme.onBackground) }
            IconButton(onClick = onShare) { Icon(Icons.Default.Share, stringResource(R.string.download_share), tint = scheme.onBackground) }
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.action_close), tint = scheme.onBackground) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outline))
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            when (state) {
                PdfState.Loading -> Message(stringResource(R.string.pdf_opening))
                is PdfState.Ready -> {
                    val bottom = WindowInsets.navigationBars.getBottom(LocalDensity.current)
                    val description = stringResource(R.string.pdf_page_of, page + 1, count)
                    val line = scheme.outline.toArgb()
                    AndroidView(
                        factory = { PdfView(it).also { made -> view = made } },
                        modifier = Modifier.fillMaxSize().windowInsetsPadding(side),
                        update = {
                            it.onPage = { at, of -> page = at; count = of }
                            it.bottomInset = bottom
                            it.lineColor = line
                            it.contentDescription = description
                            if (it.tag !== state) {
                                it.tag = state
                                it.show(state.pages)
                            }
                        },
                    )
                }
                is PdfState.Locked -> key(state) { // every try starts with an empty field
                    // The dialog also calls onDismiss after its button; only Cancel leaves the viewer.
                    var sent by remember { mutableStateOf(false) }
                    if (passwords) TextInputDialog(
                        title = stringResource(if (state.wrong) R.string.pdf_password_wrong else R.string.pdf_password), initial = "",
                        hint = stringResource(R.string.pdf_password_hint), confirmLabel = stringResource(R.string.download_open),
                        onConfirm = { sent = true; onPassword(it) }, onDismiss = { if (!sent) onClose() }, keyboardType = KeyboardType.Password,
                    ) else Message(stringResource(R.string.pdf_locked), onOpenElsewhere)
                }
                PdfState.Broken -> Message(stringResource(R.string.pdf_broken), onOpenElsewhere, onRetry)
            }
        }
    }
    if (asking) TextInputDialog(
        title = stringResource(R.string.pdf_go_to_page), initial = "", hint = "1 \u2013 $count", confirmLabel = stringResource(R.string.pdf_go),
        onConfirm = { text -> asking = false; text.trim().toIntOrNull()?.let { view?.goTo(it - 1) } }, onDismiss = { asking = false },
        validate = { it.trim().toIntOrNull() in 1..count }, keyboardType = KeyboardType.Number,
    )
}

@Composable
private fun Message(text: String, onOpenElsewhere: (() -> Unit)? = null, onRetry: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
        if (onOpenElsewhere != null) MonoButton(stringResource(R.string.pdf_open_elsewhere), onOpenElsewhere, inverted = true)
        if (onRetry != null) MonoButton(stringResource(R.string.download_retry), onRetry)
    }
}

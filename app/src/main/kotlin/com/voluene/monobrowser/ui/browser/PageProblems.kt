package com.voluene.monobrowser.ui.browser

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.PageGone
import com.voluene.monobrowser.browser.WebViewSupport
import com.voluene.monobrowser.ui.common.MonoButton

/** Covers the page area with a plain message: title, explanation, actions (mono, square, no illustration). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProblemPane(title: String, hint: String, detail: String? = null, actions: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().background(scheme.background).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Column(Modifier.widthIn(max = 520.dp)) {
            Text(title, color = scheme.onBackground, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(hint, color = scheme.onBackground.copy(alpha = 0.75f), fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
            FlowRow(
                Modifier.padding(top = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) { actions() }
            if (detail != null) {
                SelectionContainer {
                    Text(
                        detail, color = scheme.onBackground.copy(alpha = 0.55f), fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(top = 20.dp),
                    )
                }
            }
        }
    }
}

/** The tab's renderer process died ([TabManager.onRendererGone]): nothing is reloaded until the user asks. */
@Composable
fun PageGonePane(reason: PageGone, onReload: () -> Unit) {
    ProblemPane(
        title = stringResource(if (reason == PageGone.CRASHED) R.string.page_gone_crashed_title else R.string.page_gone_killed_title),
        hint = stringResource(R.string.page_gone_hint),
    ) { MonoButton(stringResource(R.string.page_gone_reload), onReload, inverted = true) }
}

/**
 * The system WebView could not be created. [missing]: the provider app is absent or disabled, so the pane explains it
 * and links to the places where it can be fixed; otherwise it was a failure to start (retry). [detail] is copyable for
 * a bug report. Either way, instead of the app crashing at every launch.
 */
@Composable
fun WebViewMissingPane(detail: String, missing: Boolean, onRetry: () -> Unit) {
    val context = LocalContext.current
    if (!missing) {
        ProblemPane(
            title = stringResource(R.string.webview_failed_title),
            hint = stringResource(R.string.webview_failed_hint),
            detail = detail,
        ) { MonoButton(stringResource(R.string.webview_missing_retry), onRetry, inverted = true) }
        return
    }
    ProblemPane(
        title = stringResource(R.string.webview_missing_title),
        hint = stringResource(R.string.webview_missing_hint),
        detail = detail,
    ) {
        MonoButton(stringResource(R.string.webview_missing_retry), onRetry, inverted = true)
        MonoButton(stringResource(R.string.webview_missing_store), { WebViewSupport.openStorePage(context) })
        MonoButton(stringResource(R.string.webview_missing_settings), {
            if (!WebViewSupport.openProviderSettings(context)) {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(null, detail))
            }
        })
    }
}

package com.voluene.monobrowser.ui.ai

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.ai.AiMode
import com.voluene.monobrowser.ai.AiPhase
import com.voluene.monobrowser.ai.AiState
import com.voluene.monobrowser.browser.AiSheet
import com.voluene.monobrowser.ui.common.IconButton
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoTextField
import com.voluene.monobrowser.ui.common.Scrim
import com.voluene.monobrowser.ui.common.SheetAnchor
import com.voluene.monobrowser.ui.common.cutoutPadding
import com.voluene.monobrowser.ui.common.maxWidth
import com.voluene.monobrowser.ui.common.rememberScreenAwareShape
import com.voluene.monobrowser.ui.common.rememberWindowClass
import com.voluene.monobrowser.ui.theme.ShapeSize

/**
 * The AI sheet (summary of a page, or questions about it): streams the answer, offers copy, save to notes (never on a
 * private tab) and read aloud. Monochrome, same card as the other sheets. [onCopy] / [onSave] / [onReadAloud] act on the text
 * the sheet shows; the sheet itself never touches storage.
 */
@Composable
fun AiSheetView(
    sheet: AiSheet,
    onCopy: (String) -> Unit,
    onSave: () -> Unit,
    onReadAloud: () -> Unit,
    onDismiss: () -> Unit,
    anchor: SheetAnchor = SheetAnchor.BOTTOM,
) {
    val scheme = MaterialTheme.colorScheme
    val fg = scheme.onBackground
    val state by sheet.state.collectAsState()
    val corners = rememberScreenAwareShape(size = ShapeSize.Container)
    val window = rememberWindowClass()
    Scrim(onDismiss) {
        Column(
            Modifier.sheetAnchor(anchor).cutoutPadding().maxWidth(minOf(window.sheetMaxWidthDp, if (anchor.atTop) 560 else 640))
                .then(corners.modifier).sheetMotion(anchor.atTop).clip(corners.shape)
                .background(scheme.background, corners.shape).border(1.dp, scheme.outline, corners.shape)
                .clickable(enabled = false) {}
                .then(if (anchor.atTop) Modifier else Modifier.navigationBarsPadding()).imePadding(),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(if (sheet.mode == AiMode.SUMMARY) R.string.ai_title_summary else R.string.ai_title_ask),
                        color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    )
                    Text(sheet.title, color = fg.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Filled.Close, stringResource(R.string.action_close), tint = fg)
                }
            }
            Column(
                Modifier.weight(1f, fill = false).heightIn(max = 480.dp).verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AiBody(sheet, state)
            }
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AiFooter(sheet, state, onCopy, onSave, onReadAloud)
                Text(
                    stringResource(R.string.ai_on_device) + if (sheet.isPrivate) "\n" + stringResource(R.string.ai_private_note) else "",
                    color = fg.copy(alpha = 0.5f), fontSize = 11.sp, lineHeight = 15.sp,
                )
            }
        }
    }
}

@Composable
private fun AiBody(sheet: AiSheet, state: AiState) {
    val fg = MaterialTheme.colorScheme.onBackground
    when (state.phase) {
        AiPhase.CHECKING -> Status(stringResource(R.string.ai_checking), busy = true)
        AiPhase.EXTRACTING -> Status(stringResource(R.string.ai_extracting), busy = true)
        AiPhase.NEEDS_DOWNLOAD -> {
            Text(stringResource(R.string.ai_download_needed), color = fg, fontSize = 15.sp, lineHeight = 21.sp)
            MonoButton(stringResource(R.string.ai_download), sheet::download, Modifier.fillMaxWidth(), inverted = true)
        }
        AiPhase.DOWNLOADING -> {
            val percent = state.progress?.let { (it * 100).toInt() }
            Status(if (percent != null) stringResource(R.string.ai_downloading_pct, percent) else stringResource(R.string.ai_downloading), busy = state.progress == null, progress = state.progress)
        }
        AiPhase.UNAVAILABLE -> Text(stringResource(unavailableRes(state.unavailable)), color = fg, fontSize = 15.sp, lineHeight = 21.sp)
        AiPhase.NO_TEXT -> Text(stringResource(R.string.ai_no_text), color = fg, fontSize = 15.sp, lineHeight = 21.sp)
        else -> Unit
    }
    // The summary / the conversation (also while it is still being written).
    if (state.turns.isNotEmpty()) {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                state.turns.forEach { turn ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        turn.question?.let { Text(it, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp) }
                        if (turn.answer.isNotBlank()) Text(turn.answer.trim(), color = fg, fontSize = 15.sp, lineHeight = 22.sp)
                    }
                }
            }
        }
    }
    if (state.phase == AiPhase.GENERATING) Status(stringResource(R.string.ai_generating), busy = true)
    if (state.truncated && state.turns.isNotEmpty()) {
        Text(stringResource(R.string.ai_truncated), color = fg.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 16.sp)
    }
    if (state.phase == AiPhase.FAILED) {
        Text(stringResource(failureRes(state.failure)), color = fg, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    }
    if (state.turns.any { it.answer.isNotBlank() } && !state.busy) {
        Text(stringResource(R.string.ai_disclaimer), color = fg.copy(alpha = 0.5f), fontSize = 11.sp, lineHeight = 15.sp)
    }
}

/** A line of status text with a thin progress line under it (indeterminate while [progress] is null and [busy]). */
@Composable
internal fun Status(text: String, busy: Boolean, progress: Float? = null) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text, color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp)
        Box(Modifier.fillMaxWidth().height(2.dp).background(scheme.outlineVariant)) {
            if (progress != null) {
                Box(Modifier.fillMaxWidth(progress).height(2.dp).background(scheme.onBackground))
            } else if (busy) {
                IndeterminateLine()
            }
        }
    }
}

@Composable
private fun IndeterminateLine() {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "ai-line")
    val x by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1100, easing = androidx.compose.animation.core.LinearEasing)),
        label = "ai-line-x",
    )
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().height(2.dp)) {
        Box(
            Modifier.padding(start = maxWidth * x * 0.7f).width(maxWidth * 0.3f).height(2.dp)
                .background(MaterialTheme.colorScheme.onBackground),
        )
    }
}

@Composable
private fun AiFooter(sheet: AiSheet, state: AiState, onCopy: (String) -> Unit, onSave: () -> Unit, onReadAloud: () -> Unit) {
    var question by remember { mutableStateOf("") }
    val hasAnswer = state.turns.any { it.answer.isNotBlank() }
    val askable = sheet.mode == AiMode.ASK && (state.phase == AiPhase.READY || state.phase == AiPhase.DONE || state.phase == AiPhase.FAILED)
    if (sheet.mode == AiMode.ASK && state.phase != AiPhase.UNAVAILABLE && state.phase != AiPhase.NO_TEXT && state.phase != AiPhase.NEEDS_DOWNLOAD && state.phase != AiPhase.DOWNLOADING) {
        fun send() {
            if (!askable || question.isBlank()) return
            sheet.ask(question)
            question = ""
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            MonoTextField(question, { question = it }, stringResource(R.string.ai_question_hint), Modifier.weight(1f), imeAction = ImeAction.Send, onDone = ::send)
            MonoButton(stringResource(R.string.ai_send), ::send, inverted = true, enabled = askable && question.isNotBlank())
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (state.phase == AiPhase.GENERATING) {
            MonoButton(stringResource(R.string.ai_stop), sheet::stop, Modifier.weight(1f))
        } else if (state.phase == AiPhase.FAILED) {
            MonoButton(stringResource(R.string.ai_retry), sheet::retry, Modifier.weight(1f), inverted = true)
        }
        if (hasAnswer && !state.busy) {
            MonoButton(stringResource(R.string.ai_copy), { onCopy(state.answerText) }, Modifier.weight(1f))
            // Notes are on disk: nothing is saved from a private tab.
            if (!sheet.isPrivate) MonoButton(stringResource(R.string.ai_save_note), onSave, Modifier.weight(1f))
            MonoButton(stringResource(R.string.menu_read_aloud), onReadAloud, Modifier.weight(1f))
        }
    }
}

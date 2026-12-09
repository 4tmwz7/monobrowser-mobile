package com.voluene.monobrowser.ui.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.voluene.monobrowser.adblock.HostUtils
import com.voluene.monobrowser.ai.agent.AgentAnswer
import com.voluene.monobrowser.ai.agent.AgentFailure
import com.voluene.monobrowser.ai.agent.AgentPhase
import com.voluene.monobrowser.ai.agent.AgentState
import com.voluene.monobrowser.ai.agent.AgentStep
import com.voluene.monobrowser.ai.agent.AgentTab
import com.voluene.monobrowser.ai.agent.ConfirmRequest
import com.voluene.monobrowser.ai.agent.StepStatus
import com.voluene.monobrowser.ai.agent.TableData
import com.voluene.monobrowser.browser.AgentSheet
import com.voluene.monobrowser.ui.common.IconButton
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoTextField
import com.voluene.monobrowser.ui.common.Scrim
import com.voluene.monobrowser.ui.common.SheetAnchor
import com.voluene.monobrowser.ui.common.cutoutPadding
import com.voluene.monobrowser.ui.common.maxWidth
import com.voluene.monobrowser.ui.common.rememberScreenAwareShape
import com.voluene.monobrowser.ui.common.rememberWindowClass
import com.voluene.monobrowser.ui.theme.MonoShape
import com.voluene.monobrowser.ui.theme.ShapeSize

/**
 * The agent sheet: a task field, the progress with a stop button, the expandable step log, the question to the user
 * before the agent changes anything (what exactly will happen; Allow / Don't allow), and the answer with its table. Same
 * card as the other AI sheets, monochrome. [onCopy] / [onSave] act on the answer; saving is not offered after a private run.
 */
@Composable
fun AgentSheetView(
    sheet: AgentSheet,
    onCopy: (String) -> Unit,
    onSave: () -> Unit,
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
                    Text(stringResource(R.string.agent_title), color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    if (state.task.isNotBlank()) {
                        Text(state.task, color = fg.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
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
                AgentBody(sheet, state)
            }
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AgentFooter(sheet, state, onCopy, onSave)
                Text(
                    stringResource(R.string.ai_on_device) + if (sheet.isPrivate) "\n" + stringResource(R.string.agent_private_note) else "",
                    color = fg.copy(alpha = 0.5f), fontSize = 11.sp, lineHeight = 15.sp,
                )
            }
        }
    }
}

@Composable
private fun AgentBody(sheet: AgentSheet, state: AgentState) {
    val fg = MaterialTheme.colorScheme.onBackground
    when (state.phase) {
        AgentPhase.CHECKING -> Status(stringResource(R.string.ai_checking), busy = true)
        AgentPhase.NEEDS_DOWNLOAD -> {
            Text(stringResource(R.string.ai_download_needed), color = fg, fontSize = 15.sp, lineHeight = 21.sp)
            MonoButton(stringResource(R.string.ai_download), sheet::download, Modifier.fillMaxWidth(), inverted = true)
        }
        AgentPhase.DOWNLOADING -> {
            val percent = state.progress?.let { (it * 100).toInt() }
            Status(
                if (percent != null) stringResource(R.string.ai_downloading_pct, percent) else stringResource(R.string.ai_downloading),
                busy = state.progress == null, progress = state.progress,
            )
        }
        AgentPhase.UNAVAILABLE -> Text(stringResource(unavailableRes(state.unavailable)), color = fg, fontSize = 15.sp, lineHeight = 21.sp)
        AgentPhase.READY -> {
            Text(stringResource(R.string.agent_examples), color = fg.copy(alpha = 0.7f), fontSize = 13.sp, lineHeight = 19.sp)
            Text(stringResource(R.string.agent_disclaimer), color = fg.copy(alpha = 0.5f), fontSize = 11.sp, lineHeight = 15.sp)
        }
        AgentPhase.RUNNING -> Status(
            if (state.step > 0) stringResource(R.string.agent_step_n, state.step) else stringResource(R.string.agent_working), busy = true,
        )
        AgentPhase.CONFIRMING -> state.pending?.let { Confirmation(it) }
        AgentPhase.DONE -> {
            state.answer?.let { Answer(it) }
            if (state.forced) Note(stringResource(R.string.agent_forced))
            Note(stringResource(R.string.agent_disclaimer))
        }
        AgentPhase.FAILED -> {
            Text(stringResource(failureText(state)), color = fg, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
            state.partialText?.let {
                Note(stringResource(R.string.agent_partial))
                SelectionContainer { Text(it, color = fg, fontSize = 14.sp, lineHeight = 20.sp) }
            }
        }
        AgentPhase.CANCELLED -> Text(stringResource(R.string.agent_stopped), color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
    if (state.steps.isNotEmpty()) StepLog(state.steps)
}

private fun failureText(state: AgentState): Int = when (state.failure) {
    AgentFailure.BAD_OUTPUT -> R.string.agent_fail_bad_output
    AgentFailure.STEP_LIMIT -> R.string.agent_fail_step_limit
    AgentFailure.TIMEOUT -> R.string.agent_fail_timeout
    AgentFailure.MODEL, null -> failureRes(state.aiFailure)
}

@Composable
private fun Note(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 16.sp)
}

@Composable
private fun Answer(answer: AgentAnswer) {
    val fg = MaterialTheme.colorScheme.onBackground
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (answer.text.isNotBlank()) Text(answer.text.trim(), color = fg, fontSize = 15.sp, lineHeight = 22.sp)
            answer.table?.takeUnless { it.isEmpty }?.let { TableView(it) }
        }
    }
}

/** A table as a grid of hairline-bordered cells: the header row bold, the columns equally wide. */
@Composable
private fun TableView(table: TableData) {
    val scheme = MaterialTheme.colorScheme
    val width = maxOf(table.columns.size, table.rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    @Composable
    fun line(cells: List<String>, bold: Boolean) {
        Row(Modifier.fillMaxWidth()) {
            for (i in 0 until width) {
                Text(
                    cells.getOrElse(i) { "" }, color = scheme.onBackground, fontSize = 12.sp, lineHeight = 16.sp,
                    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.weight(1f).border(0.5.dp, scheme.outlineVariant).padding(6.dp),
                )
            }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        if (table.columns.isNotEmpty()) line(table.columns, bold = true)
        table.rows.forEach { line(it, bold = false) }
    }
}

@Composable
private fun Confirmation(request: ConfirmRequest) {
    val scheme = MaterialTheme.colorScheme
    val fg = scheme.onBackground
    Column(
        Modifier.fillMaxWidth().border(1.dp, scheme.outline, MonoShape.medium).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (request) {
            is ConfirmRequest.Close -> {
                Text(stringResource(R.string.agent_confirm_close), color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                request.tabs.forEach { TabLine(it) }
            }
            is ConfirmRequest.Open -> {
                Text(stringResource(R.string.agent_confirm_open), color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(request.url, color = fg, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            is ConfirmRequest.Switch -> {
                Text(stringResource(R.string.agent_confirm_switch), color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                TabLine(request.tab)
            }
            is ConfirmRequest.Fill -> {
                Text(stringResource(R.string.agent_confirm_fill, siteOf(request.tab)), color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                request.entries.forEach { e ->
                    Column {
                        Text(e.label, color = fg.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            e.value + if (e.fromDetails) "  (" + stringResource(R.string.agent_from_details) + ")" else "",
                            color = fg, fontSize = 14.sp, lineHeight = 19.sp,
                        )
                    }
                }
                Note(stringResource(R.string.agent_confirm_fill_note))
            }
        }
        if (request.afterWebContent) Note(stringResource(R.string.agent_confirm_web_hint))
    }
}

private fun siteOf(tab: AgentTab): String = HostUtils.hostOfUrl(tab.url)?.removePrefix("www.") ?: tab.title

@Composable
private fun TabLine(tab: AgentTab) {
    val fg = MaterialTheme.colorScheme.onBackground
    Column {
        Text(tab.title.ifBlank { siteOf(tab) }, color = fg, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(siteOf(tab), color = fg.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The step log, collapsed to one line until the user opens it. */
@Composable
private fun StepLog(steps: List<AgentStep>) {
    val fg = MaterialTheme.colorScheme.onBackground
    var open by remember { mutableStateOf(false) }
    Text(
        if (open) stringResource(R.string.agent_log_hide) else stringResource(R.string.agent_log, steps.size),
        color = fg.copy(alpha = 0.7f), fontSize = 12.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp),
    )
    if (open) {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                steps.forEach { s ->
                    Column {
                        Text(
                            "${s.index}. ${s.tool} ${s.args}".trim(), color = fg, fontSize = 12.sp, lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        )
                        val status = when (s.status) {
                            StepStatus.OK -> ""
                            StepStatus.ERROR -> stringResource(R.string.agent_status_error) + ": "
                            StepStatus.DECLINED -> stringResource(R.string.agent_status_declined) + ": "
                            StepStatus.INVALID -> stringResource(R.string.agent_status_invalid) + ": "
                        }
                        Text(status + s.result, color = fg.copy(alpha = 0.6f), fontSize = 11.sp, lineHeight = 15.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentFooter(sheet: AgentSheet, state: AgentState, onCopy: (String) -> Unit, onSave: () -> Unit) {
    var task by remember { mutableStateOf("") }
    if (state.canStartTask) {
        fun send() {
            if (task.isBlank()) return
            sheet.run(task)
            task = ""
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            MonoTextField(task, { task = it }, stringResource(R.string.agent_task_hint), Modifier.weight(1f), imeAction = ImeAction.Send, onDone = ::send)
            MonoButton(stringResource(R.string.agent_run), ::send, inverted = true, enabled = task.isNotBlank())
        }
    }
    when (state.phase) {
        AgentPhase.RUNNING -> MonoButton(stringResource(R.string.agent_stop), sheet::cancel, Modifier.fillMaxWidth())
        AgentPhase.CONFIRMING -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.agent_deny), { sheet.confirm(false) }, Modifier.weight(1f))
            MonoButton(stringResource(R.string.agent_allow), { sheet.confirm(true) }, Modifier.weight(1f), inverted = true)
        }
        AgentPhase.DONE -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val text = state.answer?.toMarkdown().orEmpty()
            if (text.isNotBlank()) {
                MonoButton(stringResource(R.string.ai_copy), { onCopy(text) }, Modifier.weight(1f))
                // Notes are on disk: nothing is saved from a private run.
                if (!sheet.isPrivate) MonoButton(stringResource(R.string.ai_save_note), onSave, Modifier.weight(1f))
            }
            MonoButton(stringResource(R.string.agent_new_task), sheet::newTask, Modifier.weight(1f))
        }
        else -> Unit
    }
}

package com.voluene.monobrowser.ai.agent

import com.voluene.monobrowser.ai.AiFailure
import com.voluene.monobrowser.ai.PageText

/** A tab as the agent sees it: nothing but id, title, address and the few flags it may rely on. */
data class AgentTab(
    val id: Long,
    val title: String,
    val url: String,
    val isPrivate: Boolean = false,
    val active: Boolean = false,
    /** Name of its workspace (blank = the main one / not worth saying). */
    val workspace: String = "",
)

/** A bookmark or a history entry. */
data class LinkHit(val title: String, val url: String)

/** A note found by a search: [snippet] is the part of the text around the match. */
data class NoteHit(val id: String, val title: String, val snippet: String)

/** What a page's table / price list looked like, as rows of text. */
data class TableData(val columns: List<String>, val rows: List<List<String>>) {
    val isEmpty: Boolean get() = rows.isEmpty()

    /** Markdown table (for notes). Pipes and line breaks in cells are neutralized. */
    fun toMarkdown(): String {
        val width = maxOf(columns.size, rows.maxOfOrNull { it.size } ?: 0)
        if (width == 0) return ""
        fun cell(text: String) = text.replace('|', '/').replace(Regex("\\s+"), " ").trim()
        fun line(cells: List<String>) = "| " + (0 until width).joinToString(" | ") { cell(cells.getOrElse(it) { "" }) } + " |"
        return buildString {
            append(line(columns.ifEmpty { List(width) { "" } })).append('\n')
            append("|").append(" --- |".repeat(width))
            for (row in rows) append('\n').append(line(row))
        }
    }

    /** Plain text, one row per line (what the model reads), cut to [maxChars] at a line. */
    fun toText(maxChars: Int, maxRows: Int = AgentLimits.TABLE_ROWS): String {
        val lines = ArrayList<String>()
        if (columns.isNotEmpty()) lines += columns.joinToString(" | ")
        rows.take(maxRows).mapTo(lines) { it.joinToString(" | ") }
        val out = StringBuilder()
        for (line in lines) {
            if (out.length + line.length + 1 > maxChars) { out.append("\n…"); break }
            if (out.isNotEmpty()) out.append('\n')
            out.append(line)
        }
        return out.toString()
    }
}

/** What the final answer of a run is: text and, optionally, a table. */
data class AgentAnswer(val text: String, val table: TableData? = null) {
    /** Text for copy / notes. */
    fun toMarkdown(): String = listOfNotNull(text.trim().takeIf { it.isNotEmpty() }, table?.takeUnless { it.isEmpty }?.toMarkdown()).joinToString("\n\n")
}

/** A visible, fillable input of a page. [key] is how the model names it (`f3`), [signature] guards against a changed page. */
data class FormField(
    val key: String,
    val label: String,
    /** `text`, `email`, `tel`, `textarea` ... (lower case). */
    val type: String,
    val filled: Boolean,
    val signature: String,
    val autocomplete: String = "",
)

/** One value to type: field [key] (and the [signature] it had when the user saw the preview) gets [value]. */
data class FormValue(val key: String, val signature: String, val value: String)

/** One line of a fill preview: [label] gets [value]; [fromDetails] = it came from "My details". */
data class FillEntry(val label: String, val value: String, val fromDetails: Boolean)

/**
 * What the user is asked before the agent changes something. Structured (the UI words it in the app's language):
 * [afterWebContent] = the model proposed it after reading web content, which may have tried to steer it.
 */
sealed interface ConfirmRequest {
    val afterWebContent: Boolean
    fun withWebContent(value: Boolean): ConfirmRequest

    data class Close(val tabs: List<AgentTab>, override val afterWebContent: Boolean = false) : ConfirmRequest {
        override fun withWebContent(value: Boolean) = copy(afterWebContent = value)
    }

    data class Open(val url: String, override val afterWebContent: Boolean = false) : ConfirmRequest {
        override fun withWebContent(value: Boolean) = copy(afterWebContent = value)
    }

    data class Switch(val tab: AgentTab, override val afterWebContent: Boolean = false) : ConfirmRequest {
        override fun withWebContent(value: Boolean) = copy(afterWebContent = value)
    }

    /** Typing [entries] into the form of [tab]; nothing is submitted. */
    data class Fill(val tab: AgentTab, val entries: List<FillEntry>, override val afterWebContent: Boolean = false) : ConfirmRequest {
        override fun withWebContent(value: Boolean) = copy(afterWebContent = value)
    }
}

enum class StepStatus { OK, ERROR, DECLINED, INVALID }

/** One line of the step log the user can expand: the call as the agent made it and what came back (shortened). */
data class AgentStep(
    val index: Int,
    val tool: String,
    /** The arguments as compact JSON ("" when none). */
    val args: String,
    val result: String,
    val status: StepStatus,
    /** The result is (shortened) web content. */
    val untrusted: Boolean = false,
)

/** Why a run ended without an answer. */
enum class AgentFailure {
    /** The model failed; see [AgentOutcome.Failed.aiFailure]. */
    MODEL,

    /** The model kept answering with something that is not an action. */
    BAD_OUTPUT,

    /** No answer within the step limit (and none when asked to answer now). */
    STEP_LIMIT,

    /** One step of the model took too long. */
    TIMEOUT,
}

sealed interface AgentOutcome {
    val steps: List<AgentStep>

    /** [forced] = the step limit (or a loop) made the agent answer with what it had. */
    data class Answered(val answer: AgentAnswer, override val steps: List<AgentStep>, val forced: Boolean = false) : AgentOutcome

    /** [partialText] is what the model said last when it was not an action (shown as an unchecked answer), else null. */
    data class Failed(
        val reason: AgentFailure,
        override val steps: List<AgentStep>,
        val aiFailure: AiFailure? = null,
        val partialText: String? = null,
    ) : AgentOutcome
}

/** The user's data the agent may type into forms. */
interface AgentDetails {
    /** Keys with a non-blank value, in a fixed order: the model is told these names, never the values. */
    val keys: List<String>
    fun value(key: String): String?
}

/**
 * Everything the agent can do to the browser, and nothing else. The Android implementation lives in `browser/`
 * (`AgentController`); tests use a fake. The scope is the implementation's job: a run that did not start in a private tab
 * never sees private tabs, and tabs() lists only what the run may touch.
 */
interface AgentEnv {
    val details: AgentDetails

    /** The tabs of the current workspace (or of all workspaces) the agent may see. */
    fun tabs(all: Boolean): List<AgentTab>

    /** The text of the tab's page (waking / waiting for it when needed); null when it cannot be read. */
    suspend fun readTab(id: Long): PageText?

    fun switchTab(id: Long): Boolean

    /** Opens [url] in a new tab next to the others (private when the run is); returns its id. */
    fun openUrl(url: String): Long?

    /** Closes the tabs; returns how many closed. */
    fun closeTabs(ids: List<Long>): Int

    suspend fun searchBookmarks(query: String, limit: Int): List<LinkHit>
    suspend fun searchHistory(query: String, limit: Int): List<LinkHit>
    suspend fun searchNotes(query: String, limit: Int): List<NoteHit>

    suspend fun extractTable(id: Long, prices: Boolean): TableData?

    /** Visible, fillable fields of the tab's page (never passwords); null when the page cannot be read. */
    suspend fun formFields(id: Long): List<FormField>?

    /** Types the values into the page (never submits); returns how many fields were filled. */
    suspend fun fillForm(id: Long, values: List<FormValue>): Int
}

/** Numbers the agent works within (the on-device model has a small context: everything the model reads is kept short). */
data class AgentLimits(
    val maxSteps: Int = 12,
    /** Consecutive replies that were not a valid action before the run gives up. */
    val maxBadOutputs: Int = 3,
    val stepTimeoutMs: Long = 90_000,
    val toolTimeoutMs: Long = 25_000,
    val confirmTimeoutMs: Long = 180_000,
    val maxOutputTokens: Int = 384,
) {
    companion object {
        const val READ_CHARS = 1800
        const val TABS_LISTED = 30
        const val SEARCH_RESULTS = 6
        const val SNIPPETS = 5
        const val TABLE_ROWS = 25
        const val FORM_FIELDS = 15
        const val MAX_CLOSE = 20
        const val MAX_TASK_CHARS = 600
        const val MAX_ANSWER_CHARS = 4000
        const val MAX_TABLE_ROWS = 40
        const val MAX_TABLE_COLUMNS = 8
        const val LOG_RESULT_CHARS = 400
    }
}

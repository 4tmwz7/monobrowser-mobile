package com.voluene.monobrowser.ai.agent

import com.voluene.monobrowser.adblock.HostUtils
import com.voluene.monobrowser.ai.AiText
import com.voluene.monobrowser.util.UrlUtils
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What a tool run says back. [untrusted] = it contains text from the web (or the user's own saved texts): data, never instructions. */
class ToolResult(val text: String, val untrusted: Boolean = false, val ok: Boolean = true)

/** What a tool needs to look at: the browser, and the user's own words (the only source, besides "My details", of text to type). */
class ToolContext(val env: AgentEnv, val task: String)

/**
 * What a tool call turns out to be once its arguments are checked (nothing has happened yet): not valid, read-only, or a
 * change of state with the question the user is asked first. Whether that question really is asked is decided by
 * [ConfirmPolicy], in one place, not by each tool.
 */
sealed interface Plan {
    /** The arguments are wrong; [message] is what the model is told (never contains page text). */
    data class Invalid(val message: String) : Plan

    class Run(val run: suspend () -> ToolResult) : Plan

    /** [alwaysConfirm]: asked even when nothing from the web has been read yet. Anything else is asked once web content is in play. */
    class Change(val request: ConfirmRequest, val alwaysConfirm: Boolean, val run: suspend () -> ToolResult) : Plan
}

/** When the user is asked. Pure, unit-tested: this is the rule that keeps a prompt injection from acting by itself. */
object ConfirmPolicy {
    /** [tainted]: the agent has already read text from the web (tab titles, pages, search results ...) in this run. */
    fun required(change: Plan.Change, tainted: Boolean): Boolean = change.alwaysConfirm || tainted
}

/** One tool of the agent: a name and one line of usage for the prompt, and the checking of a call. */
interface AgentTool {
    val name: String

    /** The call as the prompt shows it, and what it does, in one line. */
    val usage: String

    suspend fun plan(args: JsonObject, ctx: ToolContext): Plan
}

object AgentTools {
    val all: List<AgentTool> = listOf(
        ListTabsTool, ReadTabTool, SwitchTabTool, OpenUrlTool, CloseTabsTool,
        SearchBookmarksTool, SearchHistoryTool, SearchNotesTool,
        FindInPageTool, ExtractTableTool, ListFieldsTool, FillFormTool,
    )

    /** The tool names the model may use, plus the final `answer`. */
    val names: List<String> get() = all.map { it.name } + ANSWER

    const val ANSWER = "answer"

    /** Names a model uses for the final answer. */
    val ANSWER_ALIASES = setOf("answer", "final", "final_answer", "finish", "done", "respond", "reply")

    fun find(name: String): AgentTool? = all.firstOrNull { it.name == name }
}

private fun oneLine(text: String, max: Int): String = text.replace(Regex("\\s+"), " ").trim().let { if (it.length > max) it.take(max - 1) + "…" else it }

private fun hostOf(url: String): String = HostUtils.hostOfUrl(url)?.removePrefix("www.") ?: oneLine(url, 40)

/** Runs [block] with the tab named by `id` in [args] (only tabs the agent may see), or says why there is none. */
private inline fun withTab(args: JsonObject, ctx: ToolContext, block: (AgentTab) -> Plan): Plan {
    val id = args.long("id", "tab") ?: return Plan.Invalid("Missing \"id\" (a tab id from list_tabs).")
    val tab = ctx.env.tabs(true).firstOrNull { it.id == id } ?: return Plan.Invalid("No tab $id. Use list_tabs for the ids.")
    return block(tab)
}

object ListTabsTool : AgentTool {
    override val name = "list_tabs"
    override val usage = """{"tool":"list_tabs","all":false} id | title | site of the tabs (all:true = every workspace)"""

    override suspend fun plan(args: JsonObject, ctx: ToolContext): Plan = Plan.Run {
        val tabs = ctx.env.tabs(args.bool("all") == true)
        if (tabs.isEmpty()) return@Run ToolResult("No tabs.")
        val lines = tabs.take(AgentLimits.TABS_LISTED).map { t ->
            (if (t.active) "*" else "") + t.id + " | " + oneLine(t.title.ifBlank { "(no title)" }, 70) + " | " + hostOf(t.url) +
                (if (t.isPrivate) " | private" else "") + (if (t.workspace.isNotBlank()) " | ws:" + oneLine(t.workspace, 20) else "")
        }
        val more = if (tabs.size > lines.size) "\n(+${tabs.size - lines.size} more)" else ""
        ToolResult("${tabs.size} tabs (* = open now):\n" + lines.joinToString("\n") + more, untrusted = true)
    }
}

object ReadTabTool : AgentTool {
    override val name = "read_tab"
    override val usage = """{"tool":"read_tab","id":3,"part":1} the text of tab 3 (long pages come in parts)"""

    override suspend fun plan(args: JsonObject, ctx: ToolContext): Plan = withTab(args, ctx) { tab ->
        val id = tab.id
        val part = (args.long("part", "page") ?: 1L).toInt().coerceAtLeast(1)
        Plan.Run {
            val page = ctx.env.readTab(id)
            if (page == null || page.isBlank) return@Run ToolResult("Tab $id has no text to read (not loaded, or not a web page).", ok = false)
            val parts = AiText.split(page.text, AgentLimits.READ_CHARS)
            val index = part.coerceAtMost(parts.size)
            val more = if (index < parts.size) "\n[more: part ${index + 1} of ${parts.size}]" else ""
            ToolResult("Tab $id: ${oneLine(page.title, 100)} (${hostOf(page.url)}) part $index/${parts.size}\n${parts[index - 1]}$more", untrusted = true)
        }
    }
}

object SwitchTabTool : AgentTool {
    override val name = "switch_tab"
    override val usage = """{"tool":"switch_tab","id":3} show tab 3 (the user is asked)"""

    override suspend fun plan(args: JsonObject, ctx: ToolContext): Plan = withTab(args, ctx) { tab ->
        Plan.Change(ConfirmRequest.Switch(tab), alwaysConfirm = false) {
            if (ctx.env.switchTab(tab.id)) ToolResult("Now showing tab ${tab.id}.") else ToolResult("Could not switch to tab ${tab.id}.", ok = false)
        }
    }
}

object OpenUrlTool : AgentTool {
    override val name = "open_url"
    override val usage = """{"tool":"open_url","url":"https://..."} open a page in a new tab (the user is asked)"""

    override suspend fun plan(args: JsonObject, ctx: ToolContext): Plan {
        val url = UrlGuard.normalize(args.str("url", "link", "address")) ?: return Plan.Invalid("\"url\" must be a full http(s) address.")
        // A page the user typed in the task opens without a question while nothing from the web has been read.
        return Plan.Change(ConfirmRequest.Open(url), alwaysConfirm = !UrlGuard.mentioned(ctx.task, url)) {
            val id = ctx.env.openUrl(url)
            if (id != null) ToolResult("Opened in tab $id (it may still be loading).") else ToolResult("Could not open the page.", ok = false)
        }
    }
}

object CloseTabsTool : AgentTool {
    override val name = "close_tabs"
    override val usage = """{"tool":"close_tabs","ids":[3,5]} close tabs (the user is asked)"""

    override suspend fun plan(args: JsonObject, ctx: ToolContext): Plan {
        val ids = args.longs("ids", "id", "tabs")
        if (ids.isEmpty()) return Plan.Invalid("Missing \"ids\": the tab ids to close.")
        if (ids.size > AgentLimits.MAX_CLOSE) return Plan.Invalid("At most ${AgentLimits.MAX_CLOSE} tabs at once.")
        val known = ctx.env.tabs(true)
        val tabs = ids.mapNotNull { id -> known.firstOrNull { it.id == id } }
        if (tabs.size != ids.size) return Plan.Invalid("Unknown tab id in ${ids}. Use list_tabs for the ids.")
        return Plan.Change(ConfirmRequest.Close(tabs), alwaysConfirm = true) {
            val closed = ctx.env.closeTabs(tabs.map { it.id })
            ToolResult("Closed $closed tab(s).")
        }
    }
}

internal abstract class SearchTool(override val name: String, override val usage: String) : AgentTool {
    abstract suspend fun search(env: AgentEnv, query: String): List<String>

    override suspend fun plan(args: JsonObject, ctx: ToolContext): Plan {
        val query = args.str("query", "q", "text", "search")?.take(120) ?: return Plan.Invalid("Missing \"query\".")
        return Plan.Run {
            val lines = search(ctx.env, query)
            ToolResult(if (lines.isEmpty()) "No results for \"${oneLine(query, 60)}\"." else lines.joinToString("\n"), untrusted = lines.isNotEmpty())
        }
    }
}

private fun links(hits: List<LinkHit>): List<String> = hits.map { oneLine(it.title.ifBlank { "(no title)" }, 70) + " | " + oneLine(it.url, 110) }

internal object SearchBookmarksTool : SearchTool("search_bookmarks", """{"tool":"search_bookmarks","query":"..."} title | address of matching bookmarks""") {
    override suspend fun search(env: AgentEnv, query: String) = links(env.searchBookmarks(query, AgentLimits.SEARCH_RESULTS))
}

internal object SearchHistoryTool : SearchTool("search_history", """{"tool":"search_history","query":"..."} title | address of matching visited pages""") {
    override suspend fun search(env: AgentEnv, query: String) = links(env.searchHistory(query, AgentLimits.SEARCH_RESULTS))
}

internal object SearchNotesTool : SearchTool("search_notes", """{"tool":"search_notes","query":"..."} the user's notes that match""") {
    override suspend fun search(env: AgentEnv, query: String) =
        env.searchNotes(query, AgentLimits.SEARCH_RESULTS).map { oneLine(it.title.ifBlank { "(untitled)" }, 50) + ": " + oneLine(it.snippet, 160) }
}

object FindInPageTool : AgentTool {
    override val name = "find_in_page"
    override val usage = """{"tool":"find_in_page","id":3,"query":"..."} count and context of a word in tab 3"""

    override suspend fun plan(args: JsonObject, ctx: ToolContext): Plan = withTab(args, ctx) { tab ->
        val id = tab.id
        val query = args.str("query", "q", "text")?.take(120) ?: return@withTab Plan.Invalid("Missing \"query\".")
        Plan.Run {
            val page = ctx.env.readTab(id) ?: return@Run ToolResult("Tab $id has no text to search.", ok = false)
            val found = FindInText.find(page.text, query)
            if (found.count == 0) ToolResult("\"${oneLine(query, 60)}\" is not on tab $id.")
            else ToolResult("${found.count} match(es) on tab $id:\n" + found.snippets.mapIndexed { i, s -> "${i + 1}) $s" }.joinToString("\n"), untrusted = true)
        }
    }
}

object ExtractTableTool : AgentTool {
    override val name = "extract_table"
    override val usage = """{"tool":"extract_table","id":3,"kind":"prices"} rows of the page's table, or (prices) of its products with prices"""

    override suspend fun plan(args: JsonObject, ctx: ToolContext): Plan = withTab(args, ctx) { tab ->
        val id = tab.id
        val prices = args.str("kind", "type", "mode")?.lowercase()?.let { it.startsWith("price") || it.startsWith("product") } == true
        Plan.Run {
            val table = ctx.env.extractTable(id, prices)?.takeUnless { it.isEmpty }
                ?: return@Run ToolResult("No ${if (prices) "prices" else "table"} found on tab $id.")
            val shown = if (prices) TableEnrich.withNormalizedPrices(table) else table
            ToolResult("Tab $id, ${shown.rows.size} row(s):\n" + shown.toText(1700), untrusted = true)
        }
    }
}

/** A price list with each price also written in one form, so that the model compares numbers instead of "1 299,00 zł" vs "$1,299". */
object TableEnrich {
    fun withNormalizedPrices(table: TableData): TableData {
        val rows = table.rows.map { row ->
            val price = PriceParser.first(row.joinToString(" "))
            row + (price?.normalized() ?: "")
        }
        val columns = if (table.columns.isEmpty()) emptyList() else table.columns + "price"
        return TableData(columns, rows)
    }
}

object ListFieldsTool : AgentTool {
    override val name = "list_fields"
    override val usage = """{"tool":"list_fields","id":3} the form fields of tab 3 (key | label | type | filled)"""

    override suspend fun plan(args: JsonObject, ctx: ToolContext): Plan = withTab(args, ctx) { tab ->
        val id = tab.id
        Plan.Run {
            val fields = ctx.env.formFields(id)?.filter(FieldSafety::fillable)?.take(AgentLimits.FORM_FIELDS).orEmpty()
            if (fields.isEmpty()) return@Run ToolResult("Tab $id has no form fields that can be filled.")
            ToolResult(
                "Fields of tab $id:\n" + fields.joinToString("\n") { "${it.key} | ${oneLine(it.label, 50)} | ${it.type} | ${if (it.filled) "filled" else "empty"}" },
                untrusted = true,
            )
        }
    }
}

object FillFormTool : AgentTool {
    override val name = "fill_form"
    override val usage = """{"tool":"fill_form","id":3,"fields":{"f1":"@name","f2":"@email"}} type into fields from list_fields: "@key" = My details, else exactly what the user wrote; never submits; the user sees a preview first"""

    override suspend fun plan(args: JsonObject, ctx: ToolContext): Plan = withTab(args, ctx) { tab ->
        val id = tab.id
        val wanted = fieldsOf(args)
        if (wanted.isEmpty()) return@withTab Plan.Invalid("Missing \"fields\": an object {\"f1\":\"value\"} with keys from list_fields.")
        val fields = ctx.env.formFields(id)?.filter(FieldSafety::fillable)?.take(AgentLimits.FORM_FIELDS).orEmpty()
        if (fields.isEmpty()) return@withTab Plan.Invalid("Tab $id has no form fields that can be filled.")
        val values = ArrayList<FormValue>()
        val entries = ArrayList<FillEntry>()
        for ((key, raw) in wanted) {
            val field = fields.firstOrNull { it.key == key }
                ?: return@withTab Plan.Invalid("Unknown field \"$key\". Fields: ${fields.joinToString { it.key }}.")
            val resolved = FormValues.resolve(raw, ctx.task, ctx.env.details)
            when (resolved) {
                is FormValues.Resolved.Ok -> {
                    values += FormValue(field.key, field.signature, resolved.value)
                    entries += FillEntry(field.label.ifBlank { field.key }, resolved.value, resolved.fromDetails)
                }
                is FormValues.Resolved.MissingDetail -> return@withTab Plan.Invalid("\"${resolved.key}\" is not set in My details. Tell the user in your answer.")
                FormValues.Resolved.NotFromUser -> return@withTab Plan.Invalid("The value for \"$key\" must be \"@key\" from My details or exactly what the user wrote in the task.")
            }
        }
        return@withTab Plan.Change(ConfirmRequest.Fill(tab, entries), alwaysConfirm = true) {
            val n = ctx.env.fillForm(id, values)
            ToolResult("Typed into $n field(s). Nothing was submitted; the user does that.", ok = n > 0)
        }
    }

    private fun fieldsOf(args: JsonObject): List<Pair<String, String>> {
        val node = args["fields"] ?: args["values"] ?: args["form"]
        return when (node) {
            is JsonObject -> node.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k.trim() to it } }
            is JsonArray -> node.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val key = o.str("key", "field", "id", "name") ?: return@mapNotNull null
                val value = o.str("value", "text") ?: return@mapNotNull null
                key to value
            }
            else -> emptyList()
        }
    }
}

/** Where the text typed into a form may come from. Pure, unit-tested. */
object FormValues {
    sealed interface Resolved {
        data class Ok(val value: String, val fromDetails: Boolean) : Resolved
        data class MissingDetail(val key: String) : Resolved
        data object NotFromUser : Resolved
    }

    private val REFERENCE = Regex("^(?:@|\\{\\{?|(?:details|profile|my)[.:])\\s*([a-z]+)\\s*\\}?\\}?$", RegexOption.IGNORE_CASE)
    const val MAX_VALUE = 300

    /** "@email" -> the value from "My details"; any other text only when the user wrote it in [task]. */
    fun resolve(raw: String, task: String, details: AgentDetails): Resolved {
        val text = raw.trim()
        REFERENCE.matchEntire(text)?.let { m ->
            val key = m.groupValues[1].lowercase()
            return details.value(key)?.let { Resolved.Ok(it.take(MAX_VALUE), true) } ?: Resolved.MissingDetail(key)
        }
        if (text.isEmpty() || text.length > MAX_VALUE) return Resolved.NotFromUser
        return if (squash(task).contains(squash(text))) Resolved.Ok(text, false) else Resolved.NotFromUser
    }

    private fun squash(text: String) = text.lowercase().replace(Regex("\\s+"), " ").trim()
}

/** Addresses the agent may open. Pure, unit-tested. */
object UrlGuard {
    private const val MAX = 2048

    /** [raw] as a full http(s) address (a bare host gets https://), or null. */
    fun normalize(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.length > MAX || text.any { it.isWhitespace() || it.isISOControl() }) return null
        if (UrlUtils.isHttpUrl(text)) return text.takeIf { HostUtils.hostOfUrl(it) != null }
        if (UrlUtils.looksLikeHost(text)) return "https://$text"
        return null
    }

    /** The user wrote this address (with or without scheme, `www.` and trailing slash) in the task. */
    fun mentioned(task: String, url: String): Boolean {
        fun bare(s: String) = s.lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')
        val needle = bare(url)
        return needle.isNotEmpty() && task.lowercase().contains(needle)
    }
}

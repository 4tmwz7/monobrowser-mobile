package com.voluene.monobrowser.ai.agent

import com.voluene.monobrowser.ai.PageText

/** A scripted browser for the agent tests: records everything the agent does to it. */
class FakeAgentEnv(
    tabs: List<AgentTab> = emptyList(),
    var pages: MutableMap<Long, PageText> = mutableMapOf(),
    override var details: AgentDetails = UserDetails(),
) : AgentEnv {
    val tabList = tabs.toMutableList()
    var otherWorkspaceTabs = mutableListOf<AgentTab>()
    val closed = mutableListOf<Long>()
    val opened = mutableListOf<String>()
    val switched = mutableListOf<Long>()
    val filled = mutableListOf<Pair<Long, List<FormValue>>>()
    val tables = mutableMapOf<Long, TableData>()
    val fields = mutableMapOf<Long, List<FormField>>()
    val bookmarks = mutableListOf<LinkHit>()
    val history = mutableListOf<LinkHit>()
    val notes = mutableListOf<NoteHit>()
    var readCalls = 0

    override fun tabs(all: Boolean): List<AgentTab> = if (all) tabList + otherWorkspaceTabs else tabList.toList()

    override suspend fun readTab(id: Long): PageText? {
        readCalls++
        return pages[id]
    }

    override fun switchTab(id: Long): Boolean { switched += id; return true }
    override fun openUrl(url: String): Long? { opened += url; return 100L + opened.size }
    override fun closeTabs(ids: List<Long>): Int { closed += ids; tabList.removeAll { it.id in ids }; return ids.size }
    override suspend fun searchBookmarks(query: String, limit: Int) = bookmarks.filter { query.lowercase() in (it.title + it.url).lowercase() }.take(limit)
    override suspend fun searchHistory(query: String, limit: Int) = history.filter { query.lowercase() in (it.title + it.url).lowercase() }.take(limit)
    override suspend fun searchNotes(query: String, limit: Int) = notes.filter { query.lowercase() in (it.title + it.snippet).lowercase() }.take(limit)
    override suspend fun extractTable(id: Long, prices: Boolean): TableData? = tables[id]
    override suspend fun formFields(id: Long): List<FormField>? = fields[id]
    override suspend fun fillForm(id: Long, values: List<FormValue>): Int { filled += id to values; return values.size }
}

fun tab(id: Long, title: String, url: String = "https://shop$id.example.com/p", active: Boolean = false, isPrivate: Boolean = false) =
    AgentTab(id, title, url, isPrivate, active)

fun page(id: Long, title: String, text: String) = PageText(title, "https://shop$id.example.com/p", text)

package com.voluene.monobrowser.handoff

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

class FakeHost : CobrowseHost {
    var tabs = mutableListOf<LocalTab>()
    var active: Int? = null
    val scroll = HashMap<Int, Double>()
    var nextId = 1
    var navigateHook: ((Int) -> Unit)? = null
    override fun localTabs() = tabs.map { it.copy() }
    override fun openTab(url: String, title: String): Int { val id = nextId++; tabs += LocalTab(id, url, title, false); return id }
    override fun navigateTab(tabId: Int, url: String) { navigateHook?.invoke(tabId) ?: run { val i = tabs.indexOfFirst { it.tabId == tabId }; tabs[i] = tabs[i].copy(url = url) } }
    override fun closeTab(tabId: Int) { tabs.removeAll { it.tabId == tabId } }
    override fun applyOrder(tabIds: List<Int>) { tabs = (tabIds.map { id -> tabs.first { it.tabId == id } } + tabs.filter { it.tabId !in tabIds }).toMutableList() }
    override fun activeTabId() = active
    override fun setActiveTab(tabId: Int) { active = tabId }
    override suspend fun scrollFraction(tabId: Int): Double? = scroll[tabId] ?: 0.0
    override fun scrollTo(tabId: Int, fraction: Double) { scroll[tabId] = fraction }
    fun urls() = tabs.map { it.url }
    fun set(index: Int, change: (LocalTab) -> LocalTab) { tabs[index] = change(tabs[index]) }
}

class CobrowseSessionTest {
    private class Rig {
        var clock = 1000L
        var gidCounter = 0
        val hostA = FakeHost(); val hostB = FakeHost()
        val toA = ArrayDeque<Message>(); val toB = ArrayDeque<Message>()
        val a = CobrowseSession("1".repeat(16), A, hostA, { toB += it }, { clock }, { "a" + (++gidCounter).toString(16).padStart(15, '0') })
        val b = CobrowseSession("1".repeat(16), B, hostB, { toA += it }, { clock }, { "b" + (++gidCounter).toString(16).padStart(15, '0') })
        fun flush() {
            while (toA.isNotEmpty() || toB.isNotEmpty()) {
                while (toA.isNotEmpty()) a.onMessage(toA.removeFirst())
                while (toB.isNotEmpty()) b.onMessage(toB.removeFirst())
                a.onLocalChange(); b.onLocalChange()
            }
        }
        fun start() { a.startAsInviter(); b.startAsAcceptor(); flush() }
        fun tick(ms: Long = 1) { clock += ms }
    }

    @Test fun inviterTabsAppearOnTheAcceptorInOrder() {
        val t = Rig()
        t.hostA.openTab("https://one.test/", "One"); t.hostA.openTab("https://two.test/", "Two")
        t.start()
        assertEquals(listOf("https://one.test/", "https://two.test/"), t.hostB.urls())
    }

    @Test fun openNavigateCloseAndReorderAreMirroredBothWays() {
        val t = Rig()
        t.hostA.openTab("https://one.test/", "One"); t.start()
        t.hostB.openTab("https://b-new.test/", "BN"); t.tick(); t.b.onLocalChange(); t.flush()
        assertEquals(listOf("https://one.test/", "https://b-new.test/"), t.hostA.urls())
        t.hostA.set(0) { it.copy(url = "https://one.test/next") }; t.tick(); t.a.onLocalChange(); t.flush()
        assertEquals(listOf("https://one.test/next", "https://b-new.test/"), t.hostB.urls())
        t.hostB.tabs.reverse(); t.tick(); t.b.onLocalChange(); t.flush()
        assertEquals(listOf("https://b-new.test/", "https://one.test/next"), t.hostA.urls())
        t.hostA.tabs.removeAt(0); t.tick(); t.a.onLocalChange(); t.flush()
        assertEquals(listOf("https://one.test/next"), t.hostB.urls())
    }

    @Test fun concurrentNavigationsConvergeOnTheLaterWriter() {
        val t = Rig()
        t.hostA.openTab("https://start.test/", "S"); t.start()
        t.hostA.set(0) { it.copy(url = "https://from-a.test/") }; t.tick(1); t.a.onLocalChange()
        t.hostB.set(0) { it.copy(url = "https://from-b.test/") }; t.tick(5); t.b.onLocalChange()
        t.flush()
        assertEquals(listOf("https://from-b.test/"), t.hostA.urls())
        assertEquals(listOf("https://from-b.test/"), t.hostB.urls())
    }

    @Test fun aPageStillLoadingAPeersUrlIsNotReportedBack() {
        val t = Rig()
        t.hostA.openTab("https://start.test/", "S"); t.start()
        t.hostB.navigateHook = { id -> val i = t.hostB.tabs.indexOfFirst { it.tabId == id }; t.hostB.tabs[i] = t.hostB.tabs[i].copy(loading = true) }
        t.hostA.set(0) { it.copy(url = "https://new.test/") }; t.tick(); t.a.onLocalChange(); t.flush()
        assertEquals(listOf("https://new.test/"), t.hostA.urls())
        assertEquals(listOf("https://start.test/"), t.hostB.urls())
        t.hostB.set(0) { it.copy(url = "https://new.test/", loading = false) }; t.tick(); t.b.onLocalChange(); t.flush()
        assertEquals(listOf("https://new.test/"), t.hostA.urls())
    }

    @Test fun aRedirectResultIsPropagatedOnceTheLoadFinished() {
        val t = Rig()
        t.hostA.openTab("https://start.test/", "S"); t.start()
        t.hostB.navigateHook = { id -> val i = t.hostB.tabs.indexOfFirst { it.tabId == id }; t.hostB.tabs[i] = t.hostB.tabs[i].copy(loading = true) }
        t.hostA.set(0) { it.copy(url = "https://short.test/") }; t.tick(); t.a.onLocalChange(); t.flush()
        t.hostB.set(0) { it.copy(url = "https://final.test/", loading = false) }; t.tick(); t.b.onLocalChange(); t.flush()
        assertEquals(listOf("https://final.test/"), t.hostA.urls())
    }

    @Test fun followModeAppliesTheLeadersActiveTabAndScroll() = runBlocking {
        val t = Rig()
        t.hostA.openTab("https://one.test/", "One"); t.hostA.openTab("https://two.test/", "Two"); t.start()
        t.b.setFollowing(true); t.flush()
        assertTrue(t.a.followedByPeer)
        t.hostA.active = t.hostA.tabs[1].tabId; t.hostA.scroll[t.hostA.tabs[1].tabId] = 0.5
        t.a.pollView(); t.flush()
        assertEquals(t.hostB.tabs[1].tabId, t.hostB.active)
        assertEquals(0.5, t.hostB.scroll[t.hostB.tabs[1].tabId]!!, 0.0)
        t.a.pollView()
        assertTrue(t.toB.isEmpty())
    }

    @Test fun aStoppedSessionIgnoresEverything() {
        val t = Rig()
        t.hostA.openTab("https://one.test/", "One"); t.start()
        t.b.stop()
        t.hostA.openTab("https://two.test/", "Two"); t.a.onLocalChange(); t.flush()
        assertEquals(listOf("https://one.test/"), t.hostB.urls())
    }

    @Test fun randomConcurrentEditsConverge() {
        var seed = 12345L
        fun rand(n: Int): Int { seed = (seed * 1103515245 + 12345) and 0x7fffffff; return (seed % n).toInt() }
        repeat(40) { round ->
            val t = Rig()
            t.hostA.openTab("https://seed.test/0", "s"); t.hostA.openTab("https://seed.test/1", "s"); t.start()
            repeat(25) { step ->
                val sideA = rand(2) == 0
                val host = if (sideA) t.hostA else t.hostB
                val session = if (sideA) t.a else t.b
                val tabs = host.tabs
                val op = rand(5)
                if (op == 0 || tabs.isEmpty()) host.openTab("https://n.test/$round-$step", "n")
                else if (op == 1) { val i = rand(tabs.size); host.set(i) { it.copy(url = "https://nav.test/$round-$step") } }
                else if (op == 2 && tabs.size > 1) tabs.removeAt(rand(tabs.size))
                else if (op == 3 && tabs.size > 1) { val moved = tabs.removeAt(rand(tabs.size)); tabs.add(rand(tabs.size + 1), moved) }
                t.tick(rand(3).toLong())
                session.onLocalChange()
                if (rand(3) == 0) t.flush()
            }
            t.flush(); t.tick(); t.flush()
            assertEquals("round $round", t.hostA.urls(), t.hostB.urls())
        }
    }
}

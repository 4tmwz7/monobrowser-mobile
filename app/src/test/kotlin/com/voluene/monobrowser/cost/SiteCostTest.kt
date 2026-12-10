package com.voluene.monobrowser.cost

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

class SiteCostTest {
    @get:Rule val tmp = TemporaryFolder()

    private val today = LocalDate.of(2026, 12, 8)
    private fun c(bytes: Long = 0, task: Long = 0) = CostCounters(bytes = bytes, taskMs = task, activeMs = 1000)

    @Test fun addsPerDayAndHost() {
        var d = SiteCostOps.add(emptyMap(), "2026-12-08", "a.com", c(100))
        d = SiteCostOps.add(d, "2026-12-08", "a.com", c(50))
        d = SiteCostOps.add(d, "2026-12-08", "b.com", c(7))
        d = SiteCostOps.add(d, "2026-12-07", "a.com", c(1))
        assertEquals(150, d["2026-12-08"]!!["a.com"]!!.bytes)
        assertEquals(7, d["2026-12-08"]!!["b.com"]!!.bytes)
        assertEquals(1, d["2026-12-07"]!!["a.com"]!!.bytes)
    }

    @Test fun emptyDeltasAndBadHostsAreIgnored() {
        assertTrue(SiteCostOps.add(emptyMap(), "2026-12-08", "a.com", CostCounters.EMPTY).isEmpty())
        assertTrue(SiteCostOps.add(emptyMap(), "2026-12-08", "", c(1)).isEmpty())
        assertTrue(SiteCostOps.add(emptyMap(), "2026-12-08", "x".repeat(SiteCostOps.MAX_HOST_LENGTH + 1), c(1)).isEmpty())
        assertTrue(SiteCostOps.add(emptyMap(), "2026-12-08", "chromewebdata", c(1)).isEmpty())
        assertTrue(SiteCostOps.add(emptyMap(), "2026-12-08", "null", c(1)).isEmpty())
    }

    @Test fun aDayKeepsOnlyItsMostExpensiveHosts() {
        var d: Map<String, Map<String, CostCounters>> = emptyMap()
        for (i in 1..SiteCostOps.MAX_HOSTS_PER_DAY + 20) d = SiteCostOps.add(d, "2026-12-08", "h$i.com", c(task = i * 1000L))
        val hosts = d["2026-12-08"]!!
        assertEquals(SiteCostOps.MAX_HOSTS_PER_DAY, hosts.size)
        assertTrue("h${SiteCostOps.MAX_HOSTS_PER_DAY + 20}.com" in hosts)
        assertFalse("h1.com" in hosts)
    }

    @Test fun prunesAfterThirtyDays() {
        val d = mapOf(
            "2026-12-08" to mapOf("a.com" to c(1)),
            "2026-11-09" to mapOf("a.com" to c(1)), // 29 days ago: kept
            "2026-11-08" to mapOf("a.com" to c(1)), // 30 days ago: gone
            "garbage" to mapOf("a.com" to c(1)),
            "2026-12-05" to emptyMap(),
        )
        assertEquals(setOf("2026-12-08", "2026-11-09"), SiteCostOps.prune(d, today).keys)
    }

    @Test fun topSitesOverAPeriodMostExpensiveFirst() {
        val d = mapOf(
            "2026-12-08" to mapOf("a.com" to c(task = 1000), "b.com" to c(task = 5000)),
            "2026-12-04" to mapOf("a.com" to c(task = 9000), "c.com" to c(task = 100)),
            "2026-11-20" to mapOf("old.com" to c(task = 99999)),
        )
        assertEquals(listOf("b.com", "a.com"), SiteCostOps.top(d, today, 1, 10).map { it.host })
        assertEquals(listOf("a.com", "b.com", "c.com"), SiteCostOps.top(d, today, 7, 10).map { it.host })
        assertEquals(10_000, SiteCostOps.top(d, today, 7, 10).first().counters.taskMs)
        assertEquals(1, SiteCostOps.top(d, today, 7, 1).size)
        assertEquals(5000, SiteCostOps.siteTotal(d, today, 1, "b.com").taskMs)
        assertEquals(10_000, SiteCostOps.siteTotal(d, today, 7, "a.com").taskMs)
        assertEquals(1000, SiteCostOps.siteTotal(d, today, 1, "a.com").taskMs)
        assertTrue(SiteCostOps.siteTotal(d, today, 7, "old.com").isEmpty)
        assertEquals(99999, SiteCostOps.siteTotal(d, today, 30, "old.com").taskMs)
        assertTrue(SiteCostOps.siteTotal(d, today, 1, "zzz.com").isEmpty)
    }

    @Test fun mergeAddsBothSides() {
        val a = mapOf("2026-12-08" to mapOf("a.com" to c(10)))
        val b = mapOf("2026-12-08" to mapOf("a.com" to c(5), "b.com" to c(1)), "2026-12-07" to mapOf("a.com" to c(2)))
        val m = SiteCostOps.merge(a, b)
        assertEquals(15, m["2026-12-08"]!!["a.com"]!!.bytes)
        assertEquals(1, m["2026-12-08"]!!["b.com"]!!.bytes)
        assertEquals(2, m["2026-12-07"]!!["a.com"]!!.bytes)
    }

    @Test fun sanitizeDropsNegativeAndEmptyEntries() {
        val file = SiteCostFile(
            days = mapOf(
                "2026-12-08" to mapOf(
                    "a.com" to CostCounters(bytes = -5, taskMs = 10),
                    "e.com" to CostCounters.EMPTY,
                    "" to c(1),
                    "chromewebdata" to c(500),
                ),
            ),
        )
        val clean = SiteCostOps.sanitize(file, today)
        assertEquals(setOf("a.com"), clean["2026-12-08"]!!.keys)
        assertEquals(0, clean["2026-12-08"]!!["a.com"]!!.bytes)
    }

    private fun store(file: File, now: Long = clockAt()): SiteCostStore =
        SiteCostStore(file, CoroutineScope(Job() + Dispatchers.Unconfined), { now }, { ZoneId.of("UTC") })

    private fun clockAt(): Long = today.atTime(12, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()

    @Test fun storePersistsAndReloads() {
        val file = File(tmp.root, "cost/site-cost.json")
        val first = store(file)
        first.add("a.com", c(100, task = 500))
        first.add("a.com", c(50))
        first.flush()
        assertTrue(file.exists())
        val second = store(file)
        assertEquals(listOf("a.com"), second.top(1, 5).map { it.host })
        assertEquals(150, second.siteTotal("a.com", 1).bytes)
    }

    @Test fun storeResetDeletesEverything() {
        val file = File(tmp.root, "site-cost.json")
        val s = store(file)
        s.add("a.com", c(100))
        s.flush()
        s.reset()
        assertTrue(s.top(30, 5).isEmpty())
        assertFalse(file.exists())
        assertTrue(store(file).top(30, 5).isEmpty())
    }

    @Test fun anUnreadableFileIsIgnored() {
        val file = File(tmp.root, "site-cost.json")
        file.writeText("{ not json")
        val s = store(file)
        assertTrue(s.top(30, 5).isEmpty())
        s.add("a.com", c(1))
        assertEquals(1, s.top(30, 5).size)
    }

    @Test fun savedFileHasOnlyHostsAndNumbers() {
        val file = File(tmp.root, "site-cost.json")
        val s = store(file)
        s.add("a.com", c(100))
        s.flush()
        val text = file.readText()
        assertTrue(text.contains("a.com"))
        assertFalse(text.contains("http"))
    }
}

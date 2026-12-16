package com.voluene.monobrowser.browser

import com.voluene.monobrowser.browser.ThumbnailFiles.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailFilesTest {
    @Test fun fileNamesCarryTheTabId() {
        assertEquals("42.webp", ThumbnailFiles.fileName(42))
        assertEquals(42L, ThumbnailFiles.idOf("42.webp"))
        listOf("42.webp.tmp", "42.png", "a.webp", ".webp", "-1.webp", "0.webp", "007.webp", "+7.webp").forEach {
            assertNull(it, ThumbnailFiles.idOf(it))
        }
    }

    @Test fun orphansAndForeignFilesAreDeleted() {
        val plan = ThumbnailFiles.plan(
            listOf(Entry("1.webp", 10), Entry("2.webp", 20), Entry("3.webp.tmp", 30), Entry("junk", 40)),
            keep = setOf(2, 3),
            max = 30,
        )
        assertEquals(listOf(2L), plan.load)
        assertEquals(listOf("1.webp", "3.webp.tmp", "junk"), plan.delete)
    }

    @Test fun theOldestBeyondTheCapGoAndTheRestLoadOldestFirst() {
        val files = listOf(Entry("1.webp", 400), Entry("2.webp", 100), Entry("3.webp", 300), Entry("4.webp", 200))
        val plan = ThumbnailFiles.plan(files, keep = setOf(1, 2, 3, 4), max = 2)
        assertEquals(listOf(3L, 1L), plan.load)
        assertEquals(listOf("2.webp", "4.webp"), plan.delete)
    }

    @Test fun noTabsMeansEverythingGoes() {
        val plan = ThumbnailFiles.plan(listOf(Entry("1.webp", 1)), keep = emptySet(), max = 30)
        assertEquals(emptyList<Long>(), plan.load)
        assertEquals(listOf("1.webp"), plan.delete)
    }

    @Test fun nothingThatCouldShowAPrivatePageIsPersisted() {
        fun may(tab: Boolean = false, floating: Boolean = false, glance: Boolean = false, neighbour: Boolean = false, since: Long = 10_000) =
            ThumbnailFiles.mayPersist(tab, floating, glance, neighbour, since)
        assertTrue(may())
        assertFalse(may(tab = true))
        assertFalse(may(floating = true))
        assertFalse(may(glance = true))
        assertFalse(may(neighbour = true))
        assertFalse(may(since = 100))
    }
}

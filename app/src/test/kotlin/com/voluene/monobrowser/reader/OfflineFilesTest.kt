package com.voluene.monobrowser.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineFilesTest {
    private val a = ReadingListCodec.idFor("https://a.example/page")
    private val b = ReadingListCodec.idFor("https://b.example/page")

    @Test fun namesComeFromEntryIdsOnly() {
        assertEquals("$a.mht", OfflineFiles.name(a))
        assertEquals("$a.7.part.mht", OfflineFiles.partName(a, 7))
        assertNull(OfflineFiles.name("../settings"))
        assertNull(OfflineFiles.name(""))
        assertNull(OfflineFiles.partName("${a.dropLast(1)}/", 1))
    }

    @Test fun copiesWithoutAnEntryAreOrphans() {
        val names = listOf("$a.mht", "$b.mht", "stray.txt", "$a.1.part.mht")
        assertEquals(listOf("$b.mht", "stray.txt"), OfflineFiles.orphans(names, setOf(a), dropParts = false))
        // At start no save is running: what is half written goes too.
        assertEquals(listOf("$b.mht", "stray.txt", "$a.1.part.mht"), OfflineFiles.orphans(names, setOf(a), dropParts = true))
    }
}

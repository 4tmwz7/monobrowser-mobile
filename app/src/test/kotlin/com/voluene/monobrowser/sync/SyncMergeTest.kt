package com.voluene.monobrowser.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMergeTest {
    private val now = 1_000_000_000L
    private fun e(v: String?, t: Long = 100) = SyncEntry(v, t)

    @Test fun firstSyncUnitesBothSides() {
        val r = SyncMerge.merge(base = emptyMap(), local = mapOf("a" to "A", "both" to "local"), remote = mapOf("b" to e("B"), "both" to e("remote")), now = now)
        assertEquals(mapOf("a" to "A", "both" to "local", "b" to "B"), r.local)
        assertEquals(e("A", now), r.remote["a"])
        assertEquals(e("local", now), r.remote["both"]) // this device's version of a key both have
        assertEquals(e("B"), r.remote["b"])
    }

    @Test fun remoteChangesComeIn() {
        val base = mapOf("a" to "A", "b" to "B")
        val r = SyncMerge.merge(base, local = base, remote = mapOf("a" to e("A2", 200), "b" to e(null, 200), "c" to e("C")), now = now)
        assertEquals(mapOf("a" to "A2", "c" to "C"), r.local)
        assertTrue(r.localChanged)
        assertFalse(r.remoteChanged)
    }

    @Test fun localChangesGoOut() {
        val base = mapOf("a" to "A", "b" to "B")
        val remote = mapOf("a" to e("A"), "b" to e("B"))
        val r = SyncMerge.merge(base, local = mapOf("a" to "A edited", "c" to "C"), remote = remote, now = now)
        assertEquals(e("A edited", now), r.remote["a"])
        assertEquals(e(null, now), r.remote["b"]) // deleted here -> tombstone, so it does not come back
        assertEquals(e("C", now), r.remote["c"])
        assertEquals(mapOf("a" to "A edited", "c" to "C"), r.local)
        assertFalse(r.localChanged)
    }

    @Test fun deletedHereStaysDeletedEvenIfTheFileStillHasIt() {
        val base = mapOf("x" to "X")
        val r = SyncMerge.merge(base, local = emptyMap(), remote = mapOf("x" to e("X")), now = now)
        assertNull(r.local["x"])
        assertEquals(e(null, now), r.remote["x"])
    }

    @Test fun resetFileGetsEverythingBack() {
        val base = mapOf("a" to "A")
        val r = SyncMerge.merge(base, local = base, remote = emptyMap(), now = now)
        assertEquals(mapOf("a" to "A"), r.local)
        assertEquals(e("A", now), r.remote["a"])
    }

    @Test fun oldTombstonesExpire() {
        val later = SyncMerge.TOMBSTONE_TTL_MS * 2
        val r = SyncMerge.merge(emptyMap(), emptyMap(), mapOf("old" to e(null, 0), "new" to e(null, later - 1000)), now = later)
        assertFalse("old" in r.remote)
        assertTrue("new" in r.remote)
    }

    @Test fun nothingToDoIsNoChange() {
        val base = mapOf("a" to "A")
        val r = SyncMerge.merge(base, base, mapOf("a" to e("A")), now)
        assertFalse(r.localChanged)
        assertFalse(r.remoteChanged)
    }

    @Test fun twoDevicesConverge() {
        // Phone and desktop start from the same file, each changes something, then both sync twice.
        var file = mapOf("shared" to e("S"), "gone" to e("G"))
        var phoneBase = mapOf("shared" to "S", "gone" to "G"); var phone = phoneBase
        var pcBase = phoneBase; var pc = pcBase
        phone = phone - "gone" + ("p" to "from phone")
        pc = pc + ("shared" to "S edited on pc") + ("d" to "from pc")
        fun syncPhone() { val r = SyncMerge.merge(phoneBase, phone, file, now); phone = r.local; phoneBase = r.local; file = r.remote }
        fun syncPc() { val r = SyncMerge.merge(pcBase, pc, file, now + 1); pc = r.local; pcBase = r.local; file = r.remote }
        syncPhone(); syncPc(); syncPhone()
        val expected = mapOf("shared" to "S edited on pc", "p" to "from phone", "d" to "from pc")
        assertEquals(expected, phone)
        assertEquals(expected, pc)
    }

    @Test fun codec() {
        val file = SyncFile(updatedAt = 5, updatedBy = "Pixel", collections = mapOf("bookmarks" to mapOf("k" to e("v"), "del" to e(null))))
        assertEquals(file, SyncCodec.decode(SyncCodec.encode(file)))
        assertEquals(SyncFile(), SyncCodec.decode("  "))
        assertNull(SyncCodec.decode("""{"format":"something-else"}"""))
        assertNull(SyncCodec.decode("not json"))
        val base = mapOf("bookmarks" to mapOf("k" to "v"))
        assertEquals(base, SyncCodec.decodeBase(SyncCodec.encodeBase(base)))
    }

    @Test fun aNoteEditedOnTwoDevicesKeepsBothTexts() {
        val base = mapOf("n" to "old")
        val merge = { SyncMerge.merge(base, mapOf("n" to "mine"), mapOf("n" to e("theirs")), now, conflictKey = { _, text -> "copy-$text" }) }
        val r = merge()
        assertEquals(mapOf("n" to "mine", "copy-theirs" to "theirs"), r.local)
        assertEquals("theirs", r.remote.getValue("copy-theirs").v)
        assertEquals("mine", r.remote.getValue("n").v)
        // The next sync, also of a device that never saw the conflict, makes no second copy.
        val again = SyncMerge.merge(r.local, r.local, r.remote, now + 1, conflictKey = { _, text -> "copy-$text" })
        assertFalse(again.localChanged)
        assertFalse(again.remoteChanged)
    }

    @Test fun theSameEditOnBothSidesIsNoConflict() {
        val r = SyncMerge.merge(mapOf("n" to "old"), mapOf("n" to "new"), mapOf("n" to e("new")), now, conflictKey = { _, _ -> "copy" })
        assertEquals(mapOf("n" to "new"), r.local)
        assertFalse(r.remoteChanged)
    }

    @Test fun anEditElsewhereBeatsADeletionHere() {
        val r = SyncMerge.merge(mapOf("n" to "old"), emptyMap(), mapOf("n" to e("edited")), now)
        assertEquals(mapOf("n" to "edited"), r.local)
        assertEquals(e("edited"), r.remote["n"])
        assertEquals(0, r.deletions)
    }

    @Test fun massDeletionsAreCounted() {
        val base = (1..12).associate { "k$it" to "v" }
        val remote = base.mapValues { e(it.value) }
        assertEquals(12, SyncMerge.merge(base, emptyMap(), remote, now).deletions)
        assertTrue(SyncMerge.isMassDeletion(12, 12))
        assertFalse(SyncMerge.isMassDeletion(9, 9)) // a handful is an everyday clean-up
        assertFalse(SyncMerge.isMassDeletion(12, 100))
        // Already deleted in the file: nothing is lost any more.
        assertEquals(0, SyncMerge.merge(base, emptyMap(), base.mapValues { e(null) }, now).deletions)
    }

    @Test fun dataLostHereComesBackWhenItsBaseIsForgotten() {
        val r = SyncMerge.merge(emptyMap(), emptyMap(), mapOf("a" to e("A")), now)
        assertEquals(mapOf("a" to "A"), r.local)
        assertFalse(r.remoteChanged)
    }

    @Test fun rebaseKeepsEditsMadeWhileSyncing() {
        val seen = mapOf("a" to "1", "b" to "1", "gone" to "1", "same" to "1")
        val merged = mapOf("a" to "2", "b" to "2", "same" to "1", "in" to "new")
        val current = mapOf("a" to "edited", "b" to "1", "gone" to "1", "same" to "edited", "mine" to "x")
        val r = SyncMerge.rebase(seen, merged, current)
        assertEquals(mapOf("a" to "edited", "b" to "2", "same" to "edited", "mine" to "x", "in" to "new"), r.values)
        assertEquals(setOf("a"), r.skipped) // only this one has an incoming change that was left out
        assertEquals(merged, SyncMerge.rebase(seen, merged, seen).values)
    }

    @Test fun anInterruptedWriteIsReadFromTheKeptCopy() {
        val file = SyncFile(updatedBy = "Pixel", collections = mapOf("notes" to mapOf("n" to e("text"))))
        val text = SyncCodec.encode(file)
        assertEquals(file, SyncCodec.decode("", text))
        assertEquals(file, SyncCodec.decode(text.take(text.length / 2), text))
        val newer = file.copy(updatedBy = "PC")
        assertEquals(newer, SyncCodec.decode(SyncCodec.encode(newer), text)) // another device wrote since
        assertNull(SyncCodec.decode("not json", null))
    }
}

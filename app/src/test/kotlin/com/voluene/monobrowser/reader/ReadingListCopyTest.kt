package com.voluene.monobrowser.reader

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReadingListCopyTest {
    @get:Rule val folder = TemporaryFolder()

    private val url = "https://a.example/page"
    private val id = ReadingListCodec.idFor(url)
    private val stub = ReaderArticle("Title", "a.example", "", url, emptyList())

    /** A list whose start-up cleanup has run: it drops half-written archives, also one a test has just made. */
    private fun list() = ReadingList(File(folder.root, "reading"), CoroutineScope(Dispatchers.Unconfined), File(folder.root, "offline"))
        .also { runBlocking { it.commitCopy(stub, File(folder.root, "none")) } } // queued behind the cleanup

    private suspend fun ReadingList.await(condition: (List<SavedArticleInfo>) -> Boolean) = withTimeout(5_000) { items.first(condition) }

    private fun ReadingList.part(text: String = "archive") = newCopyFile(url)!!.apply { writeText(text) }

    @Test fun aCopyAddsTheMissingEntryAndGoesWithIt() = runBlocking {
        val list = list()
        assertTrue(list.commitCopy(stub, list.part()))
        val item = list.await { it.isNotEmpty() }.single()
        assertEquals(7L, item.offlineBytes)
        assertFalse(item.hasText)
        assertEquals("$id.mht", list.copyFile(id)!!.name)

        list.remove(url)
        list.await { it.isEmpty() }
        assertNull(list.copyFile(id))
        assertEquals(emptyList<String>(), File(folder.root, "offline").list()!!.toList())
    }

    @Test fun anExistingEntryKeepsItsTextAndCanLoseItsCopy() = runBlocking {
        val list = list()
        list.save(stub.copy(blocks = listOf(ReaderBlock(BlockKind.PARAGRAPH, "Some words."))))
        list.await { it.isNotEmpty() }
        assertTrue(list.commitCopy(stub, list.part()))
        assertTrue(list.items.value.single().let { it.hasText && it.hasCopy })

        list.removeCopy(url)
        val item = list.await { entries -> entries.singleOrNull()?.hasCopy == false }.single()
        assertTrue(item.hasText)
    }

    @Test fun theStartUpLoadMayRunBeforeTheConstructorIsDone() {
        File(folder.root, "reading").mkdirs()
        File(folder.root, "reading/$id.json").writeText(ReadingListCodec.encode(stub, 1L))
        val list = ReadingList(File(folder.root, "reading"), CoroutineScope(Dispatchers.Unconfined), File(folder.root, "offline"), Dispatchers.Unconfined)
        assertEquals("Title", list.items.value.single().title)
    }

    @Test fun anEmptyArchiveIsRefused() = runBlocking {
        val list = list()
        assertFalse(list.commitCopy(stub, list.part("")))
        assertTrue(list.items.value.isEmpty())
        assertEquals(emptyList<String>(), File(folder.root, "offline").list()!!.toList())
    }

    @Test fun anEntryRemovedWhileItsCopyIsSavedStaysRemoved() = runBlocking {
        val list = list()
        list.save(stub)
        list.await { it.isNotEmpty() }
        val since = list.removalMark()
        val part = list.part()
        list.remove(url)

        assertTrue(list.removedSince(url, since))
        assertFalse(list.commitCopy(stub, part, since))
        assertTrue(list.items.value.isEmpty())
        assertEquals(emptyList<String>(), File(folder.root, "offline").list()!!.toList())

        // Asked for after the removal: saved as usual.
        assertTrue(list.commitCopy(stub, list.part(), list.removalMark()))
        assertEquals(1, list.items.value.size)
    }

    @Test fun aSaveStillAttachesToAnEntrySavedAgain() = runBlocking {
        val list = list()
        val since = list.removalMark()
        list.remove(url)
        list.save(stub)
        assertTrue(list.commitCopy(stub, list.part(), since))
        assertTrue(list.items.value.single().hasCopy)
    }

    @Test fun removalBySyncCountsToo() = runBlocking {
        val list = list()
        list.save(stub)
        list.await { it.isNotEmpty() }
        val since = list.removalMark()
        list.applySynced(list.snapshot(), emptyMap())
        assertFalse(list.commitCopy(stub, list.part(), since))
        assertTrue(list.items.value.isEmpty())
    }

    @Test fun theStartUpCleanupLeavesACopyBeingWritten() = runBlocking {
        // The list's start-up cleanup is held back until the part exists.
        val queued = mutableListOf<Runnable>()
        val held = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { queued.add(block) }
        }
        val offline = File(folder.root, "offline").apply { mkdirs() }
        val old = File(offline, "$id.1.part.mht").apply { writeText("half") }
        val list = ReadingList(File(folder.root, "reading"), CoroutineScope(Dispatchers.Unconfined), offline, held)
        val part = list.part()
        queued.toList().forEach { it.run() }
        assertFalse("the cleanup ran", old.exists())
        assertTrue(part.exists())
    }

    @Test fun leftoversGoAtStartAndSyncRemovalDeletesTheCopy() = runBlocking {
        val offline = File(folder.root, "offline").apply { mkdirs() }
        File(offline, "$id.mht").writeText("left behind")
        File(offline, "$id.1.part.mht").writeText("half")
        val list = list()
        withTimeout(5_000) { while (offline.list()!!.isNotEmpty()) delay(5) }

        assertTrue(list.commitCopy(stub, list.part()))
        list.applySynced(list.snapshot(), emptyMap())
        assertTrue(list.items.value.isEmpty())
        assertNull(list.copyFile(id))
    }

    @Test fun aDamagedEntryCountsAsLostNotAsRemoved() = runBlocking {
        val list = list()
        list.save(stub)
        list.await { it.isNotEmpty() }
        val stored = list.snapshot()
        File(folder.root, "reading/$id.json").writeText("damaged")
        assertEquals(emptyMap<String, String>(), list.snapshot())
        assertTrue(list.isDamaged(url))
        list.applySynced(emptyMap(), stored) // the sync file's copy repairs it
        assertFalse(list.isDamaged(url))
        assertEquals("Title", list.items.value.single().title)
    }

    @Test fun anEntrySavedWhileSyncingStays() = runBlocking {
        val list = list()
        val seen = list.snapshot()
        list.save(stub)
        list.await { it.isNotEmpty() }
        assertEquals(emptySet<String>(), list.applySynced(seen, seen))
        assertEquals(1, list.items.value.size)
    }
}

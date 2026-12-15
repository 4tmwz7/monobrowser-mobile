package com.voluene.monobrowser.notes

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NoteOrderTest {
    private fun note(id: String, title: String, modified: Long) = NoteMeta(id, title, "", modified)
    private val a = note("n-" + 1_700_000_000_000L.toString(36) + "-x", "banana", 300)
    private val b = note("n-" + 1_800_000_000_000L.toString(36) + "-x", "Apple", 100)
    private val c = note("old-id", "cherry", 200)
    private val blank = note("n-" + 1_750_000_000_000L.toString(36) + "-x", "", 400)

    @Test fun modifiedIsNewestFirst() {
        assertEquals(listOf("", "banana", "cherry", "Apple"), NoteOrder.sorted(listOf(a, b, c, blank), NoteSort.MODIFIED, emptyList()).map { it.title })
    }

    @Test fun createdUsesTheTimeInTheIdAndFallsBackToTheEditTime() {
        assertEquals(1_700_000_000_000L, NoteOrder.createdAt(a))
        assertEquals(200L, NoteOrder.createdAt(c))
        assertEquals(listOf("Apple", "", "banana", "cherry"), NoteOrder.sorted(listOf(a, b, c, blank), NoteSort.CREATED, emptyList()).map { it.title })
    }

    @Test fun nameIsAlphabeticalIgnoringCaseWithUntitledLast() {
        assertEquals(listOf("Apple", "banana", "cherry", ""), NoteOrder.sorted(listOf(a, b, c, blank), NoteSort.NAME, emptyList()).map { it.title })
    }

    @Test fun pinnedNotesComeFirstInTheSortOrder() {
        assertEquals(listOf("cherry", "Apple", "", "banana"), NoteOrder.sorted(listOf(a, b, c, blank), NoteSort.MODIFIED, listOf(b.id, c.id)).map { it.title })
    }

    @Test fun prefsRoundTripAndSurviveGarbage() {
        val prefs = NotesPrefs().withPinned("a", true).withPinned("b", true).withPinned("a", false).withSort(NoteSort.NAME)
        assertEquals(listOf("b"), prefs.pinned)
        assertEquals(prefs, NotesPrefs.decode(prefs.encode()))
        assertEquals(NotesPrefs(), NotesPrefs.decode("not json"))
        assertEquals(NotesPrefs(), NotesPrefs.decode(null))
        assertEquals(NoteSort.MODIFIED, NotesPrefs.decode("""{"sort":"WHATEVER","future":1}""").sort)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class NotesRepositoryExtrasTest {
    @get:Rule val temp = TemporaryFolder()

    private fun TestScope.repo(dir: File, now: () -> Long = { 1_000L }): NotesRepository {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return NotesRepository(NotesStore(dir), this, dispatcher, debounceMs = 10, clock = now)
    }

    @Test fun pinsAndSortSurviveARestartAndFilesStayPlain() = runTest {
        val dir = File(temp.root, "notes")
        val repo = repo(dir)
        val id = repo.create("# One")
        repo.setPinned(id, true)
        repo.setSort(NoteSort.NAME)
        runCurrent()
        val again = repo(dir)
        assertEquals(listOf(id), again.prefs.value.pinned)
        assertEquals(NoteSort.NAME, again.prefs.value.sort)
        assertEquals(listOf(id), again.notes.value.map { it.id }) // the prefs file is not a note
        assertEquals("# One", File(dir, "$id.md").readText())
    }

    @Test fun deletingAPinnedNoteUnpinsIt() = runTest {
        val repo = repo(File(temp.root, "notes"))
        val id = repo.create("x")
        repo.setPinned(id, true)
        repo.delete(id)
        assertFalse(repo.prefs.value.isPinned(id))
    }

    @Test fun restoreBringsADeletedNoteBack() = runTest {
        val dir = File(temp.root, "notes")
        val repo = repo(dir)
        val id = repo.create("# Keep me")
        val modified = repo.notes.value.single().modified
        repo.delete(id)
        assertTrue(repo.notes.value.isEmpty())
        repo.restore(id, "# Keep me", modified, pinned = true)
        assertEquals(listOf(id), repo.notes.value.map { it.id })
        assertEquals("# Keep me", File(dir, "$id.md").readText())
        assertTrue(repo.prefs.value.isPinned(id))
        assertEquals("# Keep me", repo.read(id))
    }

    @Test fun importCreatesNotesAndExportListsThem() = runTest {
        val repo = repo(File(temp.root, "notes"))
        repo.create("# Existing")
        val plan = NoteExport.planImport(listOf(ImportedNote("a", "# Existing\n"), ImportedNote("b", "# New one\nbody")), repo.allTexts())
        val ids = repo.importTexts(plan.texts)
        assertEquals(1, ids.size)
        val exported = repo.exportable()
        assertEquals(setOf("Existing", "New one"), exported.map { it.first }.toSet())
    }
}

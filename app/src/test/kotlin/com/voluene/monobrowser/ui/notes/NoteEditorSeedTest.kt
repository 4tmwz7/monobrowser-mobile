package com.voluene.monobrowser.ui.notes

import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.notes.NotesStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class NoteEditorSeedTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun diskNoteOpenedBeforeBackgroundLoadStartsUnloadedAndLoadsRealContent() = runTest {
        val dir = File(temp.root, "notes").apply { mkdirs() }
        File(dir, "widget-note.md").writeText("# Important\nkeep me")
        val repository = NotesRepository(
            NotesStore(dir), this, StandardTestDispatcher(testScheduler), loadInBackground = true,
        )
        // Background list load has not run yet: repository.notes is still empty (widget cold-start path).
        assertTrue(repository.notes.value.isEmpty())

        val seed = initialEditorSeed(repository, "widget-note")
        assertFalse(seed.loaded)
        assertEquals("", seed.text)

        // Editor must fetch the real content via readAsync instead of treating the note as empty.
        assertEquals("# Important\nkeep me", repository.readAsync("widget-note"))
        // Once cached, reopening starts loaded immediately without disk I/O.
        val cachedSeed = initialEditorSeed(repository, "widget-note")
        assertTrue(cachedSeed.loaded)
        assertEquals("# Important\nkeep me", cachedSeed.text)
    }

    @Test fun uncachedNoteAfterBackgroundLoadAndUnsavedDraftStartUnloaded() = runTest {
        val dir = File(temp.root, "notes").apply { mkdirs() }
        File(dir, "existing.md").writeText("body")
        val repository = NotesRepository(
            NotesStore(dir), this, StandardTestDispatcher(testScheduler), loadInBackground = true,
        )
        runCurrent()
        assertEquals(listOf("existing"), repository.notes.value.map { it.id })

        val existingSeed = initialEditorSeed(repository, "existing")
        assertFalse(existingSeed.loaded)

        val draftId = repository.draftId()
        val draftSeed = initialEditorSeed(repository, draftId)
        assertFalse(draftSeed.loaded)
        assertEquals("", repository.readAsync(draftId))
    }

    @Test fun pendingOrCreatedNoteStartsLoaded() = runTest {
        val repository = NotesRepository(
            NotesStore(File(temp.root, "notes")), this, StandardTestDispatcher(testScheduler),
        )
        val id = repository.create("# Fresh")
        val seed = initialEditorSeed(repository, id)
        assertTrue(seed.loaded)
        assertEquals("# Fresh", seed.text)
    }
}

package com.voluene.monobrowser.notes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NoteTextTest {
    @Test fun titleIsTheFirstContentLineWithoutMarkers() {
        assertEquals("Shopping", NoteText.title("# Shopping\n- milk"))
        assertEquals("Milk", NoteText.title("\n\n  - Milk"))
        assertEquals("quote", NoteText.title("> quote"))
        assertEquals("", NoteText.title("   \n\n"))
        assertEquals(80, NoteText.title("x".repeat(200)).length)
    }

    @Test fun previewSkipsTheTitleLine() {
        assertEquals("one two", NoteText.preview("# T\none\ntwo"))
        assertEquals("", NoteText.preview("only title"))
    }

    @Test fun appendPageBuildsATidyList() {
        assertEquals("- [Example](https://e.example/)\n", NoteText.appendPage("", "Example", "https://e.example/"))
        assertEquals("# Links\n- [A](https://a/)\n- [B](https://b/)\n", NoteText.appendPage("# Links\n- [A](https://a/)\n\n\n", "B", "https://b/"))
        assertEquals("- https://e.example/\n", NoteText.appendPage("", "  ", "https://e.example/"))
        assertEquals("- [a (b) c](https://e/)\n", NoteText.appendPage("", "a [b]\nc", "https://e/"))
    }

    @Test fun aNoteStopsGrowingAtTheLimitButCanAlwaysBeShortened() {
        val full = "x".repeat(NoteText.MAX_CHARS)
        assertTrue(NoteText.fits("", full))
        assertFalse(NoteText.fits(full, full + "y"))
        assertTrue(NoteText.fits(full + "yy", full + "y"))
    }

    @Test fun conflictIdIsAValidNoteIdAndDependsOnlyOnTheText() {
        val id = NoteText.conflictId("text")
        assertTrue(NotesStore(File("unused")).isValidId(id))
        assertEquals(id, NoteText.conflictId("text"))
        assertFalse(id == NoteText.conflictId("other"))
    }
}

class NotesStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun writeReadListDelete() {
        val dir = File(temp.root, "notes")
        val store = NotesStore(dir)
        assertEquals(emptyList<NoteMeta>(), store.list()) // missing directory is fine
        assertTrue(store.write("abc", "# Hello\nbody ąę"))
        assertEquals("# Hello\nbody ąę", store.read("abc"))
        assertEquals(listOf("abc"), store.list().map { it.id })
        assertEquals("Hello", store.list().single().title)
        assertFalse(File(dir, "abc.md.tmp").exists()) // atomic write leaves no temp file
        store.delete("abc")
        assertNull(store.read("abc"))
    }

    @Test fun fileIsPlainMarkdownLikeTheDesktopNote() {
        val dir = File(temp.root, "notes").apply { mkdirs() }
        File(dir, "notes.md").writeText("# From desktop\nline") // a desktop notes.md copied over
        val store = NotesStore(dir)
        assertEquals("From desktop", store.list().single().title)
        store.write("notes", "changed")
        assertEquals("changed", File(dir, "notes.md").readText())
    }

    @Test fun idsCannotEscapeTheDirectory() {
        val store = NotesStore(File(temp.root, "notes"))
        assertFalse(store.write("../evil", "x"))
        assertFalse(store.write("a/b", "x"))
        assertFalse(store.write("", "x"))
        assertNull(store.read("../evil"))
        assertFalse(File(temp.root, "evil.md").exists())
    }

    @Test fun newIdsAreValidAndUnique() {
        val store = NotesStore(File(temp.root, "notes"))
        val ids = (1..20).map { store.newId().also { id -> store.write(id, "x") } }
        assertEquals(20, ids.toSet().size)
        assertTrue(ids.all(store::isValidId))
    }

    @Test fun listIsNewestFirst() {
        val dir = File(temp.root, "notes").apply { mkdirs() }
        File(dir, "old.md").apply { writeText("old"); setLastModified(1_000_000) }
        File(dir, "new.md").apply { writeText("new"); setLastModified(5_000_000) }
        assertEquals(listOf("new", "old"), NotesStore(dir).list().map { it.id })
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class NotesRepositoryTest {
    @get:Rule val temp = TemporaryFolder()

    private fun repo(scope: TestScope, clock: () -> Long = { 0 }) =
        NotesRepository(NotesStore(File(temp.root, "notes")), scope, StandardTestDispatcher(scope.testScheduler), debounceMs = 500, clock = clock)

    @Test fun editsAreWrittenAfterTheDebounceAndFlushWritesAtOnce() = runTest {
        val repository = repo(this)
        val id = repository.create()
        repository.save(id, "first")
        runCurrent()
        assertEquals("", File(temp.root, "notes/$id.md").readText()) // not yet
        advanceTimeBy(501)
        runCurrent()
        assertEquals("first", File(temp.root, "notes/$id.md").readText())
        repository.save(id, "second")
        repository.flush()
        assertEquals("second", File(temp.root, "notes/$id.md").readText())
    }

    @Test fun aDraftLeavesNothingUntilItIsSaved() = runTest {
        val repository = repo(this)
        val id = repository.draftId()
        assertEquals("", repository.read(id))
        repository.discardIfBlank(id)
        assertTrue(repository.notes.value.isEmpty())
        assertTrue(File(temp.root, "notes").list().orEmpty().isEmpty())
        val written = repository.draftId()
        repository.save(written, "hello")
        repository.flush()
        assertEquals("hello", File(temp.root, "notes/$written.md").readText())
        assertEquals(listOf(written), repository.notes.value.map { it.id })
    }

    @Test fun listUpdatesImmediatelyAndMostRecentComesFirst() = runTest {
        var now = 1L
        val repository = repo(this) { now++ }
        val a = repository.create("# A")
        val b = repository.create("# B")
        assertEquals(listOf(b, a), repository.notes.value.map { it.id })
        repository.save(a, "# A edited")
        assertEquals(listOf(a, b), repository.notes.value.map { it.id })
        assertEquals("A edited", repository.notes.value.first().title)
        assertEquals("# A edited", repository.read(a)) // pending edit is visible before it hits the disk
    }

    @Test fun tagsAndSearchKeyFollowTheDebouncedWrite() = runTest {
        val repository = repo(this)
        val id = repository.create("# Title")
        repository.save(id, "# Title\nZażółć #kot")
        runCurrent()
        // Per keystroke: title right away, tags / search key not yet.
        assertEquals("Title", repository.notes.value.first().title)
        assertEquals(emptyList<String>(), repository.notes.value.first().tags)
        advanceTimeBy(501)
        runCurrent()
        assertEquals(listOf("kot"), repository.notes.value.first().tags)
        assertTrue(repository.notes.value.first().searchKey.contains("zazolc"))
        // An explicit flush (editor closed) updates them as well.
        repository.save(id, "# Title\n#pies")
        repository.flush()
        runCurrent()
        assertEquals(listOf("pies"), repository.notes.value.first().tags)
    }

    @Test fun previewStopsEarlyButMatchesTheFullJoin() {
        val text = "# T\n" + (1..5_000).joinToString("\n") { "line $it" }
        val full = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.drop(1).joinToString(" ").take(NoteText.MAX_PREVIEW)
        assertEquals(full, NoteText.preview(text))
        assertEquals("", NoteText.preview("# only"))
        assertEquals("a b", NoteText.preview("# t\n\n a \nb"))
    }

    @Test fun blankNotesAreDiscardedOthersKept() = runTest {
        val repository = repo(this)
        val blank = repository.create()
        val kept = repository.create("text")
        repository.discardIfBlank(blank)
        repository.discardIfBlank(kept)
        assertEquals(listOf(kept), repository.notes.value.map { it.id })
        assertFalse(File(temp.root, "notes/$blank.md").exists())
    }

    @Test fun appendPageUsesTheLatestNoteOrCreatesOne() = runTest {
        val repository = repo(this)
        val created = repository.appendPage("Site", "https://s.example/")
        assertEquals(listOf(created), repository.notes.value.map { it.id })
        val again = repository.appendPage("Other", "https://o.example/")
        assertEquals(created, again)
        assertEquals("- [Site](https://s.example/)\n- [Other](https://o.example/)\n", repository.read(created))
    }

    private fun backgroundRepo(scope: TestScope, clock: () -> Long = { 9_000_000 }) = NotesRepository(
        NotesStore(File(temp.root, "notes")), scope, StandardTestDispatcher(scope.testScheduler),
        debounceMs = 500, clock = clock, loadInBackground = true,
    )

    private fun noteOnDisk(id: String, text: String, modified: Long) {
        File(temp.root, "notes").mkdirs()
        File(temp.root, "notes/$id.md").apply { writeText(text); setLastModified(modified) }
    }

    @Test fun backgroundReadFillsTheListAfterStart() = runTest {
        noteOnDisk("old", "# Old", 1_000_000)
        noteOnDisk("new", "# New", 5_000_000)
        val repository = backgroundRepo(this)
        assertTrue(repository.notes.value.isEmpty()) // nothing read in the constructor
        runCurrent()
        assertEquals(listOf("new", "old"), repository.notes.value.map { it.id })
    }

    @Test fun noteDeletedBeforeTheBackgroundReadDoesNotComeBack() = runTest {
        noteOnDisk("gone", "# Gone", 1_000_000)
        noteOnDisk("kept", "# Kept", 2_000_000)
        val repository = backgroundRepo(this)
        repository.delete("gone")
        runCurrent()
        assertEquals(listOf("kept"), repository.notes.value.map { it.id })
        assertFalse(File(temp.root, "notes/gone.md").exists())
    }

    @Test fun editsAndNewNotesBeforeTheBackgroundReadWin() = runTest {
        noteOnDisk("a", "# A on disk", 1_000_000)
        noteOnDisk("b", "# B", 2_000_000)
        val repository = backgroundRepo(this)
        repository.save("a", "# A edited")
        val created = repository.create("# Fresh")
        runCurrent()
        val ids = repository.notes.value.map { it.id }
        assertEquals(3, ids.size) // no duplicate of "a"
        assertEquals(setOf("a", "b", created), ids.toSet())
        assertEquals("A edited", repository.notes.value.first { it.id == "a" }.title)
        assertEquals("b", ids.last()) // the untouched older note goes below the new and edited ones
    }

    @Test fun appendPageBeforeTheBackgroundReadUsesTheNewestNoteOnDisk() = runTest {
        noteOnDisk("older", "# Older\n", 1_000_000)
        noteOnDisk("newest", "# Links\n", 5_000_000)
        val repository = backgroundRepo(this)
        val id = repository.appendPage("Site", "https://s.example/")
        assertEquals("newest", id)
        assertEquals("# Links\n- [Site](https://s.example/)\n", repository.read(id))
        runCurrent()
        assertEquals(listOf("newest", "older"), repository.notes.value.map { it.id }) // no extra note
    }

    @Test fun deleteRemovesFileAndPendingEdit() = runTest {
        val repository = repo(this)
        val id = repository.create("x")
        repository.save(id, "y")
        repository.delete(id)
        repository.flush()
        assertFalse(File(temp.root, "notes/$id.md").exists())
        assertTrue(repository.notes.value.isEmpty())
    }

    @Test fun flushAsyncAndSnapshotReflectPendingAndDiskNotes() = runTest {
        val repository = repo(this)
        val a = repository.create("# A")
        val blank = repository.create("   ")
        repository.save(a, "# A updated")
        repository.flushAsync(this)
        runCurrent()
        assertEquals("# A updated", File(temp.root, "notes/$a.md").readText())
        val snap = repository.snapshot()
        assertEquals(mapOf(a to "# A updated"), snap)
        assertFalse(blank in snap)
    }

    @Test fun syncAppliesOnlyWhatChangedAndKeepsNewerEdits() = runTest {
        val repository = repo(this)
        val a = repository.create("a")
        val b = repository.create("b")
        val c = repository.create("c")
        runCurrent()
        val seen = repository.snapshot()
        repository.save(a, "a edited here") // while the sync is talking to the cloud
        val fresh = repository.create("made meanwhile")
        val skipped = repository.applySynced(seen, mapOf(a to "a from pc", b to "b from pc", "n-pc" to "new"))
        assertEquals(setOf(a), skipped)
        assertEquals("a edited here", repository.read(a))
        assertEquals("b from pc", repository.read(b))
        assertEquals("", repository.read(c))
        assertEquals(setOf(a, b, "n-pc", fresh), repository.notes.value.map { it.id }.toSet())
        runCurrent()
        assertEquals(mapOf(a to "a edited here", b to "b from pc", "n-pc" to "new", fresh to "made meanwhile"), repository.snapshot())
    }

    @Test fun aSyncedNoteDeletedMeanwhileStaysDeleted() = runTest {
        val repository = repo(this)
        val a = repository.create("a")
        runCurrent()
        val seen = repository.snapshot()
        repository.delete(a)
        assertEquals(setOf(a), repository.applySynced(seen, mapOf(a to "a from pc")))
        runCurrent()
        assertEquals(emptyMap<String, String>(), repository.snapshot())
    }

    @Test fun aLongNoteIsNeverCut() = runTest {
        val repository = repo(this)
        val long = "x".repeat(NoteText.MAX_CHARS + 10)
        repository.applySynced(emptyMap(), mapOf("n-long" to long))
        assertEquals(long, repository.snapshot()["n-long"])
        repository.save("n-long", long.dropLast(1))
        assertEquals(long.length - 1, repository.snapshot().getValue("n-long").length)
        // appendPage / appendQuote must not grow a note past MAX_CHARS
        val before = repository.read("n-long")
        repository.appendPage("Example", "https://example.com")
        repository.appendQuote("quote", "Example", "https://example.com")
        assertEquals(before, repository.read("n-long"))
    }

    @Test fun applySyncedEmitsRemovedIds() = runTest {
        val repository = repo(this)
        val a = repository.create("a")
        runCurrent()
        val seen = repository.snapshot()
        val emitted = mutableListOf<Set<String>>()
        val job = backgroundScope.launch { repository.synced.collect { emitted.add(it) } }
        runCurrent()
        repository.applySynced(seen, emptyMap())
        runCurrent()
        job.cancel()
        assertTrue(emitted.any { a in it })
    }

    @Test fun createWritesAsynchronouslyWithoutBlockingCaller() = runTest {
        val repository = repo(this)
        val id = repository.create("# Async")
        assertFalse(File(temp.root, "notes/$id.md").exists()) // not written synchronously
        assertEquals("# Async", repository.readCached(id))
        runCurrent()
        assertEquals("# Async", File(temp.root, "notes/$id.md").readText())
    }

    @Test fun deleteThenRestoreDoesNotLoseNoteToPendingDelete() = runTest {
        val repository = repo(this)
        val id = repository.create("# Keep")
        runCurrent()
        assertTrue(File(temp.root, "notes/$id.md").exists())
        repository.delete(id)
        repository.restore(id, "# Restored", modified = 42L, pinned = true)
        runCurrent()
        assertEquals("# Restored", File(temp.root, "notes/$id.md").readText())
        assertEquals(listOf(id), repository.notes.value.map { it.id })
        assertTrue(repository.prefs.value.isPinned(id))
    }

    @Test fun readAsyncLoadsUncachedDiskNoteAndPopulatesCache() = runTest {
        noteOnDisk("disk1", "# From Disk\nbody", 2_000_000)
        val repository = backgroundRepo(this)
        runCurrent()
        assertNull(repository.readCached("disk1"))
        assertEquals("# From Disk\nbody", repository.readAsync("disk1"))
        assertEquals("# From Disk\nbody", repository.readCached("disk1"))
    }

    @Test fun prefsUpdateBeforeBackgroundLoadPreservesSavedPins() = runTest {
        val dir = File(temp.root, "notes").apply { mkdirs() }
        NotesStore(dir).writePrefs(NotesPrefs(pinned = listOf("existing")))
        val repository = backgroundRepo(this)
        repository.setPinned("added", true)
        runCurrent()
        assertTrue(repository.prefs.value.isPinned("existing"))
        assertTrue(repository.prefs.value.isPinned("added"))
    }

    @Test fun discardIfBlankUsesMetadataWithoutDeletingMarkdownOnlyNote() = runTest {
        noteOnDisk("marker", "### ", 1_000_000)
        noteOnDisk("empty", "   \n ", 2_000_000)
        val repository = backgroundRepo(this)
        runCurrent()
        repository.discardIfBlank("marker")
        repository.discardIfBlank("empty")
        runCurrent()
        assertEquals(listOf("marker"), repository.notes.value.map { it.id })
        assertTrue(File(temp.root, "notes/marker.md").exists())
        assertFalse(File(temp.root, "notes/empty.md").exists())
    }

    @Test fun prefsUpdateBeforeBackgroundLoadSurvivesExitFlushAfterScopeCancel() = runTest {
        val dir = File(temp.root, "notes").apply { mkdirs() }
        val store = NotesStore(dir)
        store.writePrefs(NotesPrefs(pinned = listOf("existing")))
        val dispatcher = StandardTestDispatcher(testScheduler)
        val viewModelScope = CoroutineScope(SupervisorJob() + dispatcher)
        val repository = NotesRepository(store, viewModelScope, dispatcher, loadInBackground = true)

        // Pin changed before background preload finishes; then the Activity/ViewModel scope dies and exit flush runs on persistScope.
        repository.setPinned("added", true)
        viewModelScope.cancel()
        repository.flushAsync(this)
        runCurrent()

        val persisted = store.readPrefs()
        assertTrue(persisted.isPinned("existing"))
        assertTrue(persisted.isPinned("added"))
    }

    @Test fun trackedVersionsArePrunedOnceWritesAndDeletesSettle() = runTest {
        val repository = repo(this)
        val a = repository.create("# A")
        val b = repository.create("# B")
        val c = repository.create("")
        repository.save(c, "# Newer")
        repository.flush() // flushes c BEFORE writeInitial for c runs
        repository.save(a, "# A edited")
        repository.delete(b)
        runCurrent()
        advanceTimeBy(501)
        runCurrent()
        assertEquals("# Newer", File(temp.root, "notes/$c.md").readText())
        assertEquals(0, repository.trackedVersionCount())
    }

    @Test fun deleteForUndoDeletesUncachedNoteEvenIfUiScopeCancels() = runTest {
        noteOnDisk("uncached", "# Keep for undo", 2_000_000)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = NotesRepository(NotesStore(File(temp.root, "notes")), this, dispatcher, loadInBackground = true)
        runCurrent()
        assertNull(repository.readCached("uncached"))

        val uiScope = CoroutineScope(SupervisorJob() + dispatcher)
        val deletedText = repository.deleteForUndo("uncached")
        uiScope.launch { deletedText.await() }
        // User leaves NotesScreen immediately before IO reads the note.
        uiScope.cancel()
        runCurrent()

        assertEquals("# Keep for undo", deletedText.await())
        assertTrue(repository.notes.value.isEmpty())
        assertFalse(File(temp.root, "notes/uncached.md").exists())
    }
}

class NoteTagsTest {
    @Test fun tagsAreHashWordsButNotHeadingsUrlsOrCode() {
        val text = """
            # Heading is not a tag
            Reading list #books #Books/2026 and #to-do, (#paren)
            see https://example.com/page#section and C# and &#38;
            `#inline` code
            ```
            #fenced
            ```
            #last
        """.trimIndent()
        assertEquals(listOf("books", "books/2026", "to-do", "paren", "last"), NoteText.tags(text))
    }

    @Test fun searchMatchesTitleAndBodyIgnoringCaseAndAccents() {
        val meta = NoteMeta.of("a", "Zakupy\nmleko, chleb i żółty ser #dom", 0)
        assertTrue(NoteText.matches(meta, "ZOLTY"))
        assertTrue(NoteText.matches(meta, "zakupy chleb"))
        assertFalse(NoteText.matches(meta, "chleb masło"))
        assertTrue(NoteText.matches(meta, "  "))
        assertEquals(listOf("dom"), meta.tags)
    }

    @Test fun filterByTagThenQueryKeepsOrder() {
        val a = NoteMeta.of("a", "One #work", 3)
        val b = NoteMeta.of("b", "Two #home", 2)
        val c = NoteMeta.of("c", "Three #work report", 1)
        assertEquals(listOf("a", "c"), NoteText.filter(listOf(a, b, c), "work", "").map { it.id })
        assertEquals(listOf("c"), NoteText.filter(listOf(a, b, c), "work", "report").map { it.id })
        assertEquals(listOf("work" to 2, "home" to 1), NoteText.allTags(listOf(a, b, c)))
    }

    @Test fun appendQuoteKeepsTheNoteTidy() {
        val out = NoteText.appendQuote("Existing\n", "line one\n\n line two ", "My [page]", "https://a.com/x")
        assertEquals("Existing\n\n> line one\n> line two\n> — [My (page)](https://a.com/x)\n", out)
        assertEquals("> hi\n> — https://a.com\n", NoteText.appendQuote("", "hi", "", "https://a.com"))
        // Nothing but blanks: the page link, like "add page".
        assertEquals(NoteText.appendPage("", "T", "https://a.com"), NoteText.appendQuote("", "  \n ", "T", "https://a.com"))
    }
}

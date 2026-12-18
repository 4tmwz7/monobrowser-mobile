package com.voluene.monobrowser.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Filing a bookmark right after the star: what is added, the folder list order and the move by id. */
class BookmarkFolderPickTest {
    private fun withFolders(): Triple<BookmarkData, Long, Long> {
        val (d1, b) = BookmarkOps.addFolder(BookmarkData(), "Beta")
        val (d2, a) = BookmarkOps.addFolder(d1, "Alpha")
        return Triple(d2, a, b)
    }

    @Test fun addWithIdReturnsTheNewId() {
        val (d, _, _) = withFolders()
        val added = BookmarkOps.addBookmarkWithId(d, "https://a.com", "A", null, 7)
        assertEquals(d.nextId, added.id)
        assertEquals(added.id, added.data.bookmarks.single().id)
        assertNull(added.data.bookmarks.single().folderId)
    }

    @Test fun addWithIdIsNullWhenNothingWasAdded() {
        val d = BookmarkOps.addBookmark(BookmarkData(), "https://a.com", "A")
        val again = BookmarkOps.addBookmarkWithId(d, "https://a.com", "A")
        assertNull(again.id)
        assertSame(d, again.data)
    }

    @Test fun lastFolderGoesFirstOthersKeepPathOrder() {
        val (d, alpha, beta) = withFolders()
        assertEquals(listOf(alpha, beta), BookmarkOps.folderChoicesLastFirst(d, null).map { it.first.id })
        assertEquals(listOf(beta, alpha), BookmarkOps.folderChoicesLastFirst(d, beta).map { it.first.id })
        assertEquals(listOf(alpha, beta), BookmarkOps.folderChoicesLastFirst(d, alpha).map { it.first.id })
    }

    @Test fun deletedLastFolderIsIgnored() {
        val (d, alpha, beta) = withFolders()
        assertEquals(listOf(alpha, beta), BookmarkOps.folderChoicesLastFirst(d, 999).map { it.first.id })
    }

    @Test fun movesTheAddedBookmarkByIdNotByUrl() {
        val (d, alpha, _) = withFolders()
        // The same URL already lives in another folder; only the new bookmark moves.
        val old = BookmarkOps.addBookmark(d, "https://a.com", "A", alpha, 1)
        val added = BookmarkOps.addBookmarkWithId(old, "https://a.com", "A", null, 2)
        val beta = old.folders.first { it.name == "Beta" }.id
        val moved = BookmarkOps.moveBookmark(added.data, added.id!!, beta)
        assertEquals(beta, moved.bookmarks.first { it.id == added.id }.folderId)
        assertEquals(alpha, moved.bookmarks.first { it.id != added.id }.folderId)
    }

    @Test fun newFolderCreatesAndMovesInOneStep() {
        val added = BookmarkOps.addBookmarkWithId(BookmarkData(), "https://a.com", "A", null, 1)
        val (data, folderId) = BookmarkOps.moveToNewFolder(added.data, added.id!!, "  Reading ")
        assertEquals("Reading", data.folders.single().name)
        assertEquals(folderId, data.folders.single().id)
        assertEquals(folderId, data.bookmarks.single().folderId)
    }

    @Test fun newFolderIsNotMadeForAGoneBookmark() {
        val added = BookmarkOps.addBookmarkWithId(BookmarkData(), "https://a.com", "A", null, 1)
        val (data, folderId) = BookmarkOps.moveToNewFolder(added.data, added.id!! + 100, "Reading")
        assertEquals(null, folderId)
        assertEquals(added.data, data)
    }
}

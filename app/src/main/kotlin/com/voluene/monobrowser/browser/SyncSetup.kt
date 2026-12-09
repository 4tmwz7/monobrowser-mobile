package com.voluene.monobrowser.browser

import android.os.Looper
import com.voluene.monobrowser.data.BookmarkData
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.reader.ReadingList
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.PinnedSite
import com.voluene.monobrowser.util.StateFile
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Sync through one file in the user's cloud (Google Drive, OneDrive ...): which collections take part - bookmarks, the
 * pinned start page sites, the reading list and the notes - and how a merged result is applied. The merging itself is
 * [com.voluene.monobrowser.sync.SyncManager].
 */
internal fun createSyncManager(
    core: TabCore,
    bookmarkFile: StateFile<BookmarkData>,
    readingList: ReadingList,
    notes: NotesRepository,
    updateSettings: ((AppSettings) -> AppSettings) -> Unit,
): com.voluene.monobrowser.sync.SyncManager {
    // Sources apply their result on the main thread (the state files are changed there).
    fun <T> onMain(block: () -> T): T =
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else java.util.concurrent.FutureTask(block).also { core.mainHandler.post(it) }.get()

    return com.voluene.monobrowser.sync.SyncManager(
        core.app, core.scope,
        listOf(
            object : com.voluene.monobrowser.sync.SyncSource {
                override val name = "bookmarks"
                override suspend fun read(): Map<String, String> {
                    val (folders, bookmarks) = com.voluene.monobrowser.sync.BookmarkSync.toCollections(bookmarkFile.value)
                    return folders.mapKeys { "f\u001E" + it.key } + bookmarks.mapKeys { "b\u001E" + it.key }
                }
                override suspend fun apply(merged: Map<String, String>) {
                    val folders = merged.filterKeys { it.startsWith("f\u001E") }.mapKeys { it.key.removePrefix("f\u001E") }
                    val bookmarks = merged.filterKeys { it.startsWith("b\u001E") }.mapKeys { it.key.removePrefix("b\u001E") }
                    onMain { bookmarkFile.update { com.voluene.monobrowser.sync.BookmarkSync.fromCollections(it, folders, bookmarks, System.currentTimeMillis()) } }
                }
            },
            object : com.voluene.monobrowser.sync.SyncSource {
                override val name = "pinned"
                override suspend fun read() = core.settings.pinnedSites.associate { it.url to it.title }
                override suspend fun apply(merged: Map<String, String>) = onMain {
                    updateSettings { s ->
                        val kept = s.pinnedSites.filter { it.url in merged }.map { it.copy(title = merged.getValue(it.url)) }
                        val added = merged.filterKeys { url -> kept.none { it.url == url } }.map { (url, title) -> PinnedSite(url, title) }
                        s.copy(pinnedSites = kept + added)
                    }
                }
            },
            object : com.voluene.monobrowser.sync.SyncSource {
                override val name = "reading"
                override suspend fun read() = readingList.snapshot()
                override suspend fun apply(merged: Map<String, String>) = readingList.applySynced(merged)
            },
            object : com.voluene.monobrowser.sync.SyncSource {
                override val name = "notes"
                override suspend fun read() = notes.snapshot()
                override suspend fun apply(merged: Map<String, String>) = notes.applySynced(merged)
            },
        ),
        uri = { core.settings.syncUri },
    )
}

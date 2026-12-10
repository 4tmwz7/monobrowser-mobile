package com.voluene.monobrowser.browser

import com.voluene.monobrowser.data.BookmarkData
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.reader.ReadingList
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.PinnedSite
import com.voluene.monobrowser.util.StateFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    // Sources apply their result on the main thread without blocking a Dispatchers.IO worker.
    suspend fun <T> onMain(block: () -> T): T = withContext(Dispatchers.Main.immediate) { block() }

    val manager = com.voluene.monobrowser.sync.SyncManager(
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
    // Mark local dirty whenever any synced collection changes after initial load so onAppVisible(false) skips
    // redundant cloud SAF round-trips on brief app switches when nothing was edited.
    core.scope.launch { bookmarkFile.state.drop(1).collect { manager.markLocalDirty() } }
    core.scope.launch { core.settingsState.map { it.pinnedSites }.distinctUntilChanged().drop(1).collect { manager.markLocalDirty() } }
    core.scope.launch { readingList.items.drop(1).collect { manager.markLocalDirty() } }
    core.scope.launch { notes.notes.drop(1).collect { manager.markLocalDirty() } }
    return manager
}

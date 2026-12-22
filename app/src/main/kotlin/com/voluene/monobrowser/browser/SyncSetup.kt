package com.voluene.monobrowser.browser

import com.voluene.monobrowser.data.BookmarkData
import com.voluene.monobrowser.notes.NoteText
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.reader.ReadingList
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.PinnedSite
import com.voluene.monobrowser.sync.BookmarkSync
import com.voluene.monobrowser.sync.SyncMerge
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
                private fun collect(data: BookmarkData): Map<String, String> {
                    val (folders, bookmarks) = BookmarkSync.toCollections(data)
                    return folders.mapKeys { "f\u001E" + it.key } + bookmarks.mapKeys { "b\u001E" + it.key }
                }
                override suspend fun read(): Map<String, String> {
                    val snapshot = bookmarkFile.value
                    bookmarkFile.flush()
                    return collect(snapshot)
                }
                override suspend fun apply(seen: Map<String, String>, merged: Map<String, String>): Set<String> {
                    val skipped = onMain {
                        var skipped = emptySet<String>()
                        bookmarkFile.update { data ->
                            val rebased = SyncMerge.rebase(seen, merged, collect(data))
                            skipped = rebased.skipped
                            val folders = rebased.values.filterKeys { it.startsWith("f\u001E") }.mapKeys { it.key.removePrefix("f\u001E") }
                            val bookmarks = rebased.values.filterKeys { it.startsWith("b\u001E") }.mapKeys { it.key.removePrefix("b\u001E") }
                            BookmarkSync.fromCollections(data, folders, bookmarks, System.currentTimeMillis())
                        }
                        skipped
                    }
                    bookmarkFile.flush()
                    return skipped
                }
                // The whole file is one unit: when it was unreadable, every bookmark missing here is lost, not deleted.
                override fun lost(key: String) = bookmarkFile.lost
                override fun recovered() = bookmarkFile.lossHandled()
            },
            object : com.voluene.monobrowser.sync.SyncSource {
                override val name = "pinned"
                override suspend fun read(): Map<String, String> {
                    val snapshot = core.settings.pinnedSites
                    core.flushSettings()
                    return snapshot.associate { it.url to it.title }
                }
                override suspend fun apply(seen: Map<String, String>, merged: Map<String, String>): Set<String> {
                    val skipped = onMain {
                        var skipped = emptySet<String>()
                        updateSettings { s ->
                            val rebased = SyncMerge.rebase(seen, merged, s.pinnedSites.associate { it.url to it.title })
                            skipped = rebased.skipped
                            val wanted = rebased.values
                            val kept = s.pinnedSites.filter { it.url in wanted }.map { it.copy(title = wanted.getValue(it.url)) }
                            val added = wanted.filterKeys { url -> kept.none { it.url == url } }.map { (url, title) -> PinnedSite(url, title) }
                            s.copy(pinnedSites = kept + added)
                        }
                        skipped
                    }
                    core.flushSettings()
                    return skipped
                }
            },
            object : com.voluene.monobrowser.sync.SyncSource {
                override val name = "reading"
                override suspend fun read() = readingList.snapshot()
                override suspend fun apply(seen: Map<String, String>, merged: Map<String, String>) = readingList.applySynced(seen, merged)
                override fun lost(key: String) = readingList.isDamaged(key)
            },
            object : com.voluene.monobrowser.sync.SyncSource {
                override val name = "notes"
                override suspend fun read() = notes.snapshot()
                override suspend fun apply(seen: Map<String, String>, merged: Map<String, String>) = notes.applySynced(seen, merged)
                // Edited on two devices: the other text stays as a note of its own.
                override val conflictKey = { _: String, text: String -> NoteText.conflictId(text) }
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

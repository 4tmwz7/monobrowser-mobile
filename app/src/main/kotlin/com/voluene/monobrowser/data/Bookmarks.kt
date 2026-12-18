package com.voluene.monobrowser.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Bookmark(
    val id: Long,
    val url: String,
    val title: String = "",
    /** null = top level. */
    val folderId: Long? = null,
    /** Epoch milliseconds, 0 = unknown. */
    val createdAt: Long = 0,
)

@Serializable
data class BookmarkFolder(val id: Long, val name: String, val parentId: Long? = null)

/** Whole bookmark tree; ids are shared by folders and bookmarks. Stored as `bookmarks.json`. */
@Serializable
data class BookmarkData(
    val version: Int = 1,
    val nextId: Long = 1,
    val folders: List<BookmarkFolder> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    /**
     * Start page selection: ids of bookmarks and folders (they share one id space) in the order the user picked
     * them. Kept here, next to the data it points into, so that deleting a bookmark or folder drops it from the
     * selection in the same operation; unknown ids are ignored and removed by [BookmarkCodec.sanitize]. A file
     * without the field loads with an empty selection. Device-local: it is not part of sync or export.
     */
    val startPage: List<Long> = emptyList(),
)

/** A folder shown on the start page: its direct bookmarks and sub-folders. */
data class StartFolder(val folder: BookmarkFolder, val bookmarks: List<Bookmark>, val subfolders: List<BookmarkFolder>)

/** What the start page shows from the bookmarks: single bookmarks and folder sections, both in selection order. */
data class StartContent(val bookmarks: List<Bookmark>, val folders: List<StartFolder>) {
    val isEmpty: Boolean get() = bookmarks.isEmpty() && folders.isEmpty()
}

data class ImportResult(val data: BookmarkData, val added: Int, val skipped: Int)

/** Pure operations on [BookmarkData]; every function returns a new value. */
object BookmarkOps {
    const val MAX_NAME = 200

    fun findByUrl(data: BookmarkData, url: String): Bookmark? = data.bookmarks.firstOrNull { it.url == url }

    fun folder(data: BookmarkData, id: Long?): BookmarkFolder? = id?.let { fid -> data.folders.firstOrNull { it.id == fid } }

    fun childFolders(data: BookmarkData, parent: Long?): List<BookmarkFolder> =
        data.folders.filter { it.parentId == parent }.sortedBy { it.name.lowercase() }

    fun childBookmarks(data: BookmarkData, folder: Long?): List<Bookmark> = data.bookmarks.filter { it.folderId == folder }

    /** More tabs than this from "Open all in tabs" asks first. */
    const val OPEN_ALL_CONFIRM_OVER = 10

    /** "Open all in tabs" of a folder: its own web bookmarks (not the subfolders'), in the folder's order, no duplicates. */
    fun openAllUrls(data: BookmarkData, folder: Long): List<String> =
        childBookmarks(data, folder).map { it.url }.filter { com.voluene.monobrowser.util.UrlUtils.isHttpUrl(it) }.distinct()

    /** Names from the top level down to [folderId] (empty for the top level). */
    fun path(data: BookmarkData, folderId: Long?): List<String> {
        val names = ArrayList<String>()
        var current = folder(data, folderId)
        var guard = 0
        while (current != null && guard++ < 64) {
            names.add(0, current.name)
            current = folder(data, current.parentId)
        }
        return names
    }

    /** [folderId] and every folder below it. */
    fun descendants(data: BookmarkData, folderId: Long): Set<Long> {
        val result = linkedSetOf(folderId)
        var added = true
        while (added) {
            added = false
            for (f in data.folders) if (f.parentId in result && result.add(f.id)) added = true
        }
        return result
    }

    private fun cleanName(name: String) = name.trim().take(MAX_NAME)

    /** Adds a bookmark; the same URL in the same folder is not added twice. */
    fun addBookmark(data: BookmarkData, url: String, title: String, folderId: Long? = null, now: Long = 0): BookmarkData {
        val target = folderId?.takeIf { folder(data, it) != null }
        if (data.bookmarks.any { it.url == url && it.folderId == target }) return data
        val bookmark = Bookmark(data.nextId, url, cleanName(title), target, now)
        return data.copy(nextId = data.nextId + 1, bookmarks = data.bookmarks + bookmark)
    }

    fun removeBookmark(data: BookmarkData, id: Long): BookmarkData = pruneStart(data.copy(bookmarks = data.bookmarks.filterNot { it.id == id }))

    /** Removes every bookmark of [url] (the star in the menu). */
    fun removeByUrl(data: BookmarkData, url: String): BookmarkData = pruneStart(data.copy(bookmarks = data.bookmarks.filterNot { it.url == url }))

    fun editBookmark(data: BookmarkData, id: Long, title: String, url: String): BookmarkData =
        data.copy(bookmarks = data.bookmarks.map { if (it.id == id) it.copy(title = cleanName(title), url = url.trim().ifEmpty { it.url }) else it })

    fun moveBookmark(data: BookmarkData, id: Long, folderId: Long?): BookmarkData {
        val target = folderId?.takeIf { folder(data, it) != null }
        return data.copy(bookmarks = data.bookmarks.map { if (it.id == id) it.copy(folderId = target) else it })
    }

    fun addFolder(data: BookmarkData, name: String, parentId: Long? = null): Pair<BookmarkData, Long> {
        val parent = parentId?.takeIf { folder(data, it) != null }
        val id = data.nextId
        val label = cleanName(name).ifEmpty { "?" }
        return data.copy(nextId = id + 1, folders = data.folders + BookmarkFolder(id, label, parent)) to id
    }

    fun renameFolder(data: BookmarkData, id: Long, name: String): BookmarkData {
        val label = cleanName(name)
        if (label.isEmpty()) return data
        return data.copy(folders = data.folders.map { if (it.id == id) it.copy(name = label) else it })
    }

    /** Moves a folder; a move into itself or one of its descendants is ignored. */
    fun moveFolder(data: BookmarkData, id: Long, parentId: Long?): BookmarkData {
        if (parentId != null && (parentId in descendants(data, id) || folder(data, parentId) == null)) return data
        return data.copy(folders = data.folders.map { if (it.id == id) it.copy(parentId = parentId) else it })
    }

    /** Deletes the folder with everything inside it. */
    fun deleteFolder(data: BookmarkData, id: Long): BookmarkData {
        val doomed = descendants(data, id)
        return pruneStart(data.copy(
            folders = data.folders.filterNot { it.id in doomed },
            bookmarks = data.bookmarks.filterNot { it.folderId in doomed },
        ))
    }

    // --- Start page selection ---

    const val MAX_START = 100

    /** Drops ids that no longer name a bookmark or folder, and duplicates (order kept). */
    fun pruneStart(data: BookmarkData): BookmarkData {
        if (data.startPage.isEmpty()) return data
        val live = HashSet<Long>().apply { data.folders.forEach { add(it.id) }; data.bookmarks.forEach { add(it.id) } }
        val kept = data.startPage.filter { it in live }.distinct().take(MAX_START)
        return if (kept == data.startPage) data else data.copy(startPage = kept)
    }

    fun isOnStart(data: BookmarkData, id: Long): Boolean = id in data.startPage

    /** Appends a bookmark or folder to the start page (unknown ids and ones already there are ignored). */
    fun addToStart(data: BookmarkData, id: Long): BookmarkData {
        val exists = data.folders.any { it.id == id } || data.bookmarks.any { it.id == id }
        if (!exists || id in data.startPage || data.startPage.size >= MAX_START) return data
        return data.copy(startPage = data.startPage + id)
    }

    fun removeFromStart(data: BookmarkData, id: Long): BookmarkData =
        if (id in data.startPage) data.copy(startPage = data.startPage - id) else data

    fun toggleStart(data: BookmarkData, id: Long): BookmarkData =
        if (id in data.startPage) removeFromStart(data, id) else addToStart(data, id)

    /** The start page's content: selected bookmarks and folder sections that still exist, in selection order. */
    fun startContent(data: BookmarkData): StartContent {
        val bookmarks = ArrayList<Bookmark>()
        val folders = ArrayList<StartFolder>()
        val bookmarkById = data.bookmarks.associateBy { it.id }
        val folderById = data.folders.associateBy { it.id }
        for (id in data.startPage.distinct()) {
            bookmarkById[id]?.let { bookmarks.add(it); continue }
            folderById[id]?.let { folders.add(StartFolder(it, childBookmarks(data, it.id), childFolders(data, it.id))) }
        }
        return StartContent(bookmarks, folders)
    }

    /** All folders with their display path, for the "move to" picker (sorted by path). */
    fun folderChoices(data: BookmarkData, exclude: Set<Long> = emptySet()): List<Pair<BookmarkFolder, String>> =
        data.folders.filter { it.id !in exclude }.map { it to path(data, it.id).joinToString(" / ") }.sortedBy { it.second.lowercase() }

    /** [folderChoices] with [last] (the folder picked most recently, if it still exists) moved to the top. */
    fun folderChoicesLastFirst(data: BookmarkData, last: Long?, exclude: Set<Long> = emptySet()): List<Pair<BookmarkFolder, String>> {
        val choices = folderChoices(data, exclude)
        val first = choices.firstOrNull { it.first.id == last } ?: return choices
        return listOf(first) + choices.filter { it !== first }
    }

    /** Result of [addBookmarkWithId]: the new data and the id of the bookmark just added (null = nothing was added). */
    data class Added(val data: BookmarkData, val id: Long?)

    /** [addBookmark] that also says which bookmark it created, so it can be moved afterwards by id (not by URL). */
    fun addBookmarkWithId(data: BookmarkData, url: String, title: String, folderId: Long? = null, now: Long = 0): Added {
        val result = addBookmark(data, url, title, folderId, now)
        return Added(result, if (result.nextId != data.nextId) data.nextId else null)
    }

    /** Creates a top-level folder [name] and moves bookmark [id] into it in one step; also returns the folder's id. */
    fun moveToNewFolder(data: BookmarkData, id: Long, name: String): Pair<BookmarkData, Long?> {
        // The bookmark went away meanwhile: no folder is made for nothing.
        if (data.bookmarks.none { it.id == id }) return data to null
        val (withFolder, folderId) = addFolder(data, name)
        return moveBookmark(withFolder, id, folderId) to folderId
    }

    /** Merges imported entries in O(N); entries with a non-http(s) URL or already present (same URL + folder) are skipped. */
    fun importInto(data: BookmarkData, entries: List<PortableBookmark>, now: Long = 0): ImportResult {
        val folders = ArrayList(data.folders)
        val bookmarks = ArrayList(data.bookmarks)
        val folderIndex = HashMap<Pair<Long?, String>, Long>(folders.size * 2)
        for (f in folders) folderIndex[f.parentId to f.name] = f.id
        val existingKeys = HashSet<Pair<Long?, String>>(bookmarks.size * 2)
        for (b in bookmarks) existingKeys.add(b.folderId to b.url)
        var nextId = data.nextId
        var added = 0
        var skipped = 0
        for (entry in entries) {
            val url = entry.url.trim()
            if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) { skipped++; continue }
            var parent: Long? = null
            for (raw in entry.folder) {
                val name = cleanName(raw)
                if (name.isEmpty()) continue
                val key = parent to name
                val existingId = folderIndex[key]
                if (existingId != null) {
                    parent = existingId
                } else {
                    val id = nextId++
                    folders.add(BookmarkFolder(id, name, parent))
                    folderIndex[key] = id
                    parent = id
                }
            }
            if (!existingKeys.add(parent to url)) {
                skipped++
                continue
            }
            val created = BookmarksIo.parseIso(entry.createdAt) ?: now
            bookmarks.add(Bookmark(nextId++, url, cleanName(entry.title.ifBlank { url }), parent, created))
            added++
        }
        return ImportResult(data.copy(nextId = nextId, folders = folders, bookmarks = bookmarks), added, skipped)
    }

    fun toPortable(data: BookmarkData): List<PortableBookmark> {
        val folderById = data.folders.associateBy { it.id }
        val pathCache = HashMap<Long?, List<String>>(folderById.size + 1)
        val sortKeyCache = HashMap<Long?, String>(folderById.size + 1)
        pathCache[null] = emptyList()
        sortKeyCache[null] = ""
        fun cachedPath(folderId: Long?): List<String> = pathCache.getOrPut(folderId) {
            val names = ArrayList<String>()
            var current = folderId?.let(folderById::get)
            var guard = 0
            while (current != null && guard++ < 64) {
                names.add(0, current.name)
                current = current.parentId?.let(folderById::get)
            }
            names
        }
        fun sortKey(folderId: Long?): String = sortKeyCache.getOrPut(folderId) {
            cachedPath(folderId).joinToString("/").lowercase()
        }
        // Folder order: top-level bookmarks first, then by folder path, keeping insertion order inside a folder.
        val ordered = data.bookmarks.sortedWith(compareBy({ cachedPath(it.folderId).isNotEmpty() }, { sortKey(it.folderId) }))
        return ordered.map {
            PortableBookmark(it.url, it.title, if (it.createdAt > 0) BookmarksIo.formatIso(it.createdAt) else null, cachedPath(it.folderId))
        }
    }
}

object BookmarkCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }

    fun encode(data: BookmarkData): String = json.encodeToString(BookmarkData.serializer(), sanitize(data))

    fun decode(text: String): BookmarkData? =
        runCatching { sanitize(json.decodeFromString(BookmarkData.serializer(), text)) }.getOrNull()

    /** Drops duplicate ids, orphaned/cyclic folder links and bookmarks without a URL; keeps `nextId` above every id. */
    fun sanitize(data: BookmarkData): BookmarkData {
        val seen = HashSet<Long>()
        val folderIds = data.folders.filter { it.id > 0 && it.name.isNotBlank() }.map { it.id }.toSet()
        var folders = data.folders.filter { it.id in folderIds && seen.add(it.id) }
            .map { if (it.parentId != null && (it.parentId !in folderIds || it.parentId == it.id)) it.copy(parentId = null) else it }
        // Break cycles: a folder whose ancestor chain does not end at the top level is moved to the top.
        val byId = folders.associateBy { it.id }
        folders = folders.map { f ->
            var cur: Long? = f.parentId
            var steps = 0
            while (cur != null && steps++ <= folders.size) cur = byId[cur]?.parentId
            if (cur != null) f.copy(parentId = null) else f
        }
        val ids = folders.map { it.id }.toSet()
        val bookmarks = data.bookmarks.filter { it.id > 0 && it.url.isNotBlank() && seen.add(it.id) }
            .map { if (it.folderId != null && it.folderId !in ids) it.copy(folderId = null) else it }
        val maxId = maxOf(folders.maxOfOrNull { it.id } ?: 0L, bookmarks.maxOfOrNull { it.id } ?: 0L)
        return BookmarkOps.pruneStart(BookmarkData(nextId = maxOf(data.nextId, maxId + 1, 1L), folders = folders, bookmarks = bookmarks, startPage = data.startPage))
    }
}

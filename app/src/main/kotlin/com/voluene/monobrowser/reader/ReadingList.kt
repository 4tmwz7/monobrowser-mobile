package com.voluene.monobrowser.reader

import com.voluene.monobrowser.util.writeTextAtomically
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * A saved page in the list (without its text). [minutes] is 0 for an entry without reader text (a page saved for offline
 * use that is not an article); [offlineBytes] is the size of its saved copy, 0 when there is none.
 */
data class SavedArticleInfo(
    val id: String, val url: String, val title: String, val site: String, val minutes: Int, val savedAt: Long,
    val offlineBytes: Long = 0,
) {
    val hasCopy: Boolean get() = offlineBytes > 0
    val hasText: Boolean get() = minutes > 0
}

/**
 * "Read later": reader-view articles saved as JSON files (`<dir>/<id>.json`, id = hash of the URL, so saving a
 * page twice replaces it). Everything needed to read offline is in the file. The codec is pure and unit-tested.
 */
object ReadingListCodec {
    @Serializable
    private data class StoredBlock(val k: String, val t: String)

    @Serializable
    private data class Stored(
        val version: Int = 1,
        val url: String,
        val title: String = "",
        val site: String = "",
        val byline: String = "",
        val savedAt: Long = 0,
        val blocks: List<StoredBlock> = emptyList(),
        val lang: String = "",
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun idFor(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.trim().toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    fun encode(article: ReaderArticle, savedAt: Long): String = json.encodeToString(
        Stored.serializer(),
        Stored(
            url = article.url, title = article.title, site = article.site, byline = article.byline, savedAt = savedAt,
            blocks = article.blocks.map { StoredBlock(it.kind.name, it.text) }, lang = article.language,
        ),
    )

    /** The article and when it was saved; null for a damaged file. Unknown block kinds read as paragraphs. */
    fun decode(text: String): Pair<ReaderArticle, Long>? {
        val stored = runCatching { json.decodeFromString(Stored.serializer(), text) }.getOrNull() ?: return null
        if (stored.url.isBlank()) return null
        val blocks = stored.blocks.map { b ->
            ReaderBlock(BlockKind.entries.firstOrNull { it.name == b.k } ?: BlockKind.PARAGRAPH, b.t)
        }
        return ReaderArticle(stored.title, stored.site, stored.byline, stored.url, blocks, stored.lang) to stored.savedAt
    }

    /** The list row of a stored entry. */
    fun info(id: String, article: ReaderArticle, savedAt: Long, offlineBytes: Long = 0): SavedArticleInfo = SavedArticleInfo(
        id, article.url, article.title, article.site, if (article.blocks.isEmpty()) 0 else article.readingMinutes, savedAt, offlineBytes,
    )
}

/**
 * The entries are `<dir>/<id>.json`; an entry may have a saved copy of its page (a web archive, see [OfflineFiles]) in
 * [archiveDir], which goes when the entry goes. File changes run one at a time, in the order they were asked for.
 */
class ReadingList(
    private val dir: File,
    private val scope: CoroutineScope,
    private val archiveDir: File = File(dir.parentFile, OfflineFiles.DIR),
    /** Runs one file change at a time (tests replace it to hold them back). */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val lane: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) {
    private val _items = MutableStateFlow<List<SavedArticleInfo>>(emptyList())
    /** Newest first. */
    val items: StateFlow<List<SavedArticleInfo>> = _items.asStateFlow()

    /** Sync runs on a thread of its own: it and the lane share this. */
    private val lock = Any()

    /** Names of the copies being written by this process: the start-up cleanup must not take them. */
    private val savingParts: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Counts entry removals; [removedAt] is when each entry was last removed (see [removalMark]). */
    private val removals = AtomicLong()
    private val removedAt = ConcurrentHashMap<String, Long>()

    init {
        scope.launch(lane) {
            synchronized(lock) {
                deleteOrphans(dropParts = true)
                reload()
            }
        }
    }

    private fun file(id: String) = File(dir, "$id.json")

    private fun archive(id: String): File? = OfflineFiles.name(id)?.let { File(archiveDir, it) }

    private fun entryFiles() = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()

    private fun reload() {
        _items.value = entryFiles().mapNotNull { f ->
            val (article, savedAt) = runCatching { ReadingListCodec.decode(f.readText()) }.getOrNull() ?: return@mapNotNull null
            val id = f.name.removeSuffix(".json")
            ReadingListCodec.info(id, article, savedAt, archive(id)?.length() ?: 0)
        }.sortedByDescending { it.savedAt }
    }

    private fun deleteOrphans(dropParts: Boolean) {
        val names = archiveDir.list()?.toList() ?: return
        val ids = entryFiles().mapTo(HashSet()) { it.name.removeSuffix(".json") }
        OfflineFiles.orphans(names, ids, dropParts).filter { it !in savingParts }.forEach { File(archiveDir, it).delete() }
    }

    fun isSaved(url: String): Boolean = _items.value.any { it.url == url }

    private fun mutate(change: () -> Unit) {
        scope.launch(lane) {
            synchronized(lock) {
                change()
                reload()
            }
        }
    }

    private fun write(article: ReaderArticle) {
        dir.mkdirs()
        runCatching { writeTextAtomically(file(ReadingListCodec.idFor(article.url)), ReadingListCodec.encode(article, System.currentTimeMillis())) }
    }

    fun save(article: ReaderArticle) = mutate { write(article) }

    /** Removes the entry and its saved copy. */
    fun remove(url: String) {
        val id = ReadingListCodec.idFor(url)
        noteRemoved(id) // at once: a save that finishes before the files are gone must already know
        mutate {
            file(id).delete()
            archive(id)?.delete()
        }
    }

    private fun noteRemoved(id: String) {
        removedAt[id] = removals.incrementAndGet()
    }

    /** Taken when a save is asked for; [commitCopy] then does not bring back an entry removed since. */
    fun removalMark(): Long = removals.get()

    fun removedSince(url: String, mark: Long): Boolean = (removedAt[ReadingListCodec.idFor(url)] ?: 0) > mark

    /** Deletes the saved copy; the entry stays. */
    fun removeCopy(url: String) = mutate { archive(ReadingListCodec.idFor(url))?.delete() }

    /** Where a new copy of [url]'s page is to be written; hand it to [commitCopy] when complete. */
    fun newCopyFile(url: String): File? {
        val name = OfflineFiles.partName(ReadingListCodec.idFor(url), System.nanoTime()) ?: return null
        if (!archiveDir.isDirectory && !archiveDir.mkdirs()) return null
        savingParts.add(name)
        return File(archiveDir, name)
    }

    /**
     * Makes [part] the saved copy of [entry]'s page, adding the entry when it is missing (an existing one keeps its text
     * and date). False, with [part] deleted, when the file is missing, empty or cannot be moved into place, or the entry
     * was removed after [since] (a [removalMark]) and not saved again.
     */
    suspend fun commitCopy(entry: ReaderArticle, part: File, since: Long = removalMark()): Boolean = withContext(lane) {
        synchronized(lock) {
            val id = ReadingListCodec.idFor(entry.url)
            val target = archive(id)
            val ok = target != null && part.length() > 0 && run {
                if (!file(id).isFile && !removedSince(entry.url, since)) write(entry)
                file(id).isFile && part.renameTo(target)
            }
            if (!ok) part.delete()
            savingParts.remove(part.name)
            reload()
            ok
        }
    }

    /** The saved copy of entry [id], if there is one. */
    fun copyFile(id: String): File? = archive(id)?.takeIf { it.isFile && it.length() > 0 }

    /** Sync: url -> stored article JSON, for every saved article (blocking). */
    fun snapshot(): Map<String, String> =
        entryFiles().mapNotNull { f ->
            val text = runCatching { f.readText() }.getOrNull() ?: return@mapNotNull null
            ReadingListCodec.decode(text)?.first?.url?.let { it to text }
        }.toMap()

    /** Sync: makes the list match [articles] (url -> article JSON; blocking). Saved copies stay on their device. */
    fun applySynced(articles: Map<String, String>) = synchronized(lock) {
        dir.mkdirs()
        val current = snapshot()
        articles.forEach { (url, text) ->
            if (current[url] != text && ReadingListCodec.decode(text) != null) runCatching { writeTextAtomically(file(ReadingListCodec.idFor(url)), text) }
        }
        current.keys.filter { it !in articles }.forEach {
            val id = ReadingListCodec.idFor(it)
            noteRemoved(id)
            file(id).delete()
        }
        deleteOrphans(dropParts = false)
        reload()
    }

    /** Blocking read of a saved article (call off the main thread). */
    fun load(id: String): ReaderArticle? = read(id)?.first

    /** Blocking read of one list row (call off the main thread; the list itself may not be loaded yet). */
    fun info(id: String): SavedArticleInfo? =
        read(id)?.let { (article, savedAt) -> ReadingListCodec.info(id, article, savedAt, copyFile(id)?.length() ?: 0) }

    private fun read(id: String): Pair<ReaderArticle, Long>? =
        if (!OfflineFiles.isValidId(id)) null
        else runCatching { ReadingListCodec.decode(file(id).readText()) }.getOrNull()
}

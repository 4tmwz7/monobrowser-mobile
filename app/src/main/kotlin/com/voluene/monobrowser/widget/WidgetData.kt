package com.voluene.monobrowser.widget

import android.content.Context
import com.voluene.monobrowser.MonoApp
import com.voluene.monobrowser.data.HistoryDb
import com.voluene.monobrowser.data.TopSite
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.download.DownloadItem
import com.voluene.monobrowser.download.DownloadRepository
import com.voluene.monobrowser.notes.NotesStore
import com.voluene.monobrowser.reader.ReadAloudState
import com.voluene.monobrowser.reader.ReadingListCodec
import com.voluene.monobrowser.reader.SavedArticleInfo
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.SettingsCodec
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * What the widgets show, read straight from the app's own files (blocking: call off the main thread). No network, nothing
 * from private tabs: they never write to the reading list, notes or history, and their downloads are filtered out here.
 */
internal object WidgetData {
    private const val TOP_SITES_WINDOW_MS = 90L * 24 * 60 * 60 * 1000

    fun settings(context: Context): AppSettings =
        runCatching { File(context.filesDir, "settings.json").takeIf { it.isFile }?.readText()?.let(SettingsCodec::decode) }.getOrNull() ?: AppSettings()

    private class CachedArticle(val modified: Long, val length: Long, val info: SavedArticleInfo?)
    private val articles = ConcurrentHashMap<String, CachedArticle>()

    /** Newest saved articles ([take] of them) and how many there are in all; unreadable files do not count. */
    fun readingList(context: Context, take: Int): Pair<List<SavedArticleInfo>, Int> {
        val files = File(context.filesDir, "reading").listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
        val items = files.mapNotNull { f ->
            val modified = f.lastModified()
            val length = f.length()
            val cached = articles[f.path]?.takeIf { it.modified == modified && it.length == length }
            (cached ?: CachedArticle(modified, length, article(f)).also { articles[f.path] = it }).info
        }.sortedByDescending { it.savedAt }
        return items.take(take) to items.size
    }

    private fun article(file: File): SavedArticleInfo? {
        val (article, savedAt) = runCatching { ReadingListCodec.decode(file.readText()) }.getOrNull() ?: return null
        return SavedArticleInfo(file.name.removeSuffix(".json"), article.url, article.title, article.site, article.readingMinutes, savedAt)
    }

    /** The most recently edited note with any text: [NoteCard.Model], or null. */
    fun latestNote(context: Context): NoteCard.Model? {
        val store = NotesStore(File(context.filesDir, "notes"))
        val files = File(context.filesDir, "notes").listFiles { f -> f.isFile && f.name.endsWith(NotesStore.EXTENSION) }.orEmpty()
        for (file in files.sortedByDescending { it.lastModified() }.take(8)) {
            val id = file.name.removeSuffix(NotesStore.EXTENSION)
            val text = store.read(id) ?: continue
            NoteCard.build(id, text, file.lastModified())?.let { return it }
        }
        return null
    }

    /** Pinned sites first, then the most visited ones (what the start page shows). */
    fun topSites(context: Context, settings: AppSettings, limit: Int): List<TopSite> {
        val pinned = settings.pinnedSites.mapNotNull { p -> TopSites.hostKey(p.url)?.let { TopSite(p.url, p.title, it) } }
        val counts = runCatching { history(context).mostVisited(System.currentTimeMillis() - TOP_SITES_WINDOW_MS) }.getOrDefault(emptyList())
        return TopSites.merge(pinned, TopSites.pick(counts, settings.hiddenTopSites.toSet(), limit), limit)
    }

    @Volatile private var fallbackHistoryDb: HistoryDb? = null
    private fun history(context: Context): HistoryDb =
        (context.applicationContext as? MonoApp)?.historyDb
            ?: fallbackHistoryDb
            ?: synchronized(this) { fallbackHistoryDb ?: HistoryDb(context).also { fallbackHistoryDb = it } }

    /** The app's downloads without those started in private tabs. */
    fun downloads(context: Context): List<DownloadItem> = runCatching {
        val repository = DownloadRepository(context)
        val items = repository.items()
        val private = repository.privateIds() // read after the ids: a private id is marked before it is listed
        items.filterNot { it.id in private }
    }.getOrDefault(emptyList())

    fun readAloud(context: Context): ReadAloudState? = (context.applicationContext as? MonoApp)?.readAloudIfStarted?.state?.value
}

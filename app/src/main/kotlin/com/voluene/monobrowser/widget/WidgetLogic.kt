package com.voluene.monobrowser.widget

import com.voluene.monobrowser.data.TopSite
import com.voluene.monobrowser.download.DownloadItem
import com.voluene.monobrowser.download.DownloadStatus
import com.voluene.monobrowser.notes.NoteText
import com.voluene.monobrowser.reader.ReadAloudState
import com.voluene.monobrowser.reader.SavedArticleInfo
import java.net.URI

/** Pure helpers shared by the home screen widgets (no Android types; unit-tested). */
object WidgetText {
    /** Collapses whitespace; at most [max] characters, ending in an ellipsis when cut. */
    fun shorten(text: String, max: Int): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        if (max <= 0) return ""
        if (flat.length <= max) return flat
        return flat.take(max - 1).trimEnd() + "…"
    }

    /** The letter a site or file gets as its icon: first letter or digit, upper case; [fallback] when there is none. */
    fun monogram(text: String, fallback: Char = '•'): String {
        val c = text.firstOrNull { it.isLetterOrDigit() } ?: return fallback.toString()
        return c.uppercaseChar().toString()
    }

    /** Joins the non-blank parts with a middle dot. */
    fun joinMeta(vararg parts: String): String = parts.filter { it.isNotBlank() }.joinToString(" · ")

    /** `www.example.com/path` -> `example.com`; the input itself when it has no host. */
    fun hostOf(url: String): String {
        val host = runCatching { URI(url.trim()).host }.getOrNull()?.lowercase()?.removePrefix("www.")
        return host?.takeIf { it.isNotEmpty() } ?: url
    }
}

/** How many rows / tiles fit a widget of a given size (the launcher reports it in dp). */
object WidgetSizing {
    /** Rows of [rowDp] each that fit under a [headerDp] header, within [min]..[max]. [heightDp] <= 0 (unknown) gives [fallback]. */
    fun rows(heightDp: Int, headerDp: Int, rowDp: Int, min: Int, max: Int, fallback: Int = max): Int {
        if (heightDp <= 0 || rowDp <= 0) return fallback.coerceIn(min, max)
        return ((heightDp - headerDp) / rowDp).coerceIn(min, max)
    }
}

/** "Read later" widget: newest saved articles. */
object ReadingRows {
    const val MAX_ROWS = 5

    data class Row(val id: String, val title: String, val site: String, val minutes: Int, val monogram: String)
    data class Model(val total: Int, val rows: List<Row>)

    /** [items] newest first (as [com.voluene.monobrowser.reader.ReadingList.items]); at most [rows] shown. */
    fun build(items: List<SavedArticleInfo>, rows: Int): Model = Model(
        total = items.size,
        rows = items.take(rows.coerceIn(0, MAX_ROWS)).map {
            val title = it.title.ifBlank { it.site }.ifBlank { WidgetText.hostOf(it.url) }
            Row(it.id, WidgetText.shorten(title, 90), WidgetText.shorten(it.site.ifBlank { WidgetText.hostOf(it.url) }, 40), it.minutes, WidgetText.monogram(it.site.ifBlank { title }))
        },
    )

    /** `site · 6 min · offline`; [minutes] and [offline] are the localized pieces. */
    fun meta(row: Row, minutesLabel: String, offlineLabel: String): String = WidgetText.joinMeta(row.site, minutesLabel, offlineLabel)
}

/** Start page tiles widget. The last cell is "Add" (it opens a new tab with the keyboard up). */
object TileCells {
    const val COLUMNS = 4
    const val MAX_ROWS = 3

    sealed interface Cell {
        data class Site(val url: String, val label: String, val host: String, val monogram: String, val pinned: Boolean) : Cell
        data object Add : Cell
    }

    /** Rows of tiles that fit [heightDp] (a row of tiles is about 68 dp, plus 16 dp of padding). */
    fun rowsFor(heightDp: Int): Int = WidgetSizing.rows(heightDp, headerDp = 16, rowDp = 68, min = 1, max = MAX_ROWS, fallback = 2)

    /** [sites] in start page order (pinned first); [capacity] cells including the "Add" cell; no duplicate hosts. */
    fun build(sites: List<TopSite>, capacity: Int): List<Cell> {
        if (capacity <= 0) return emptyList()
        val seen = HashSet<String>()
        val cells = ArrayList<Cell>()
        for (site in sites) {
            if (cells.size >= capacity - 1) break
            if (!seen.add(site.host)) continue
            val label = site.title.takeIf { it.isNotBlank() && it.length <= 18 } ?: com.voluene.monobrowser.data.TopSites.label(site.host).replaceFirstChar { it.uppercase() }
            cells.add(Cell.Site(site.url, WidgetText.shorten(label, 14), site.host, WidgetText.monogram(site.host), site.pinned))
        }
        cells.add(Cell.Add)
        return cells
    }
}

/** Quick note widget: the most recently edited note. */
object NoteCard {
    const val BODY_CHARS = 160

    data class Model(val id: String, val title: String, val body: String, val tags: List<String>, val modified: Long)

    /** Null when there is no note with any text. [id]/[modified] come from the note list, [text] is the file. */
    fun build(id: String, text: String, modified: Long): Model? {
        if (text.isBlank()) return null
        val title = NoteText.title(text)
        val body = body(text)
        return Model(id, WidgetText.shorten(title.ifBlank { text.trim() }, 60), body, NoteText.tags(text).take(3), modified)
    }

    /** Text after the title line (line breaks kept, at most [BODY_CHARS] characters, at most 5 lines). */
    fun body(text: String): String {
        val lines = text.lineSequence().map { it.trimEnd() }.dropWhile { it.isBlank() }.drop(1).filter { it.isNotBlank() }.take(5).toList()
        val joined = lines.joinToString("\n")
        return if (joined.length <= BODY_CHARS) joined else joined.take(BODY_CHARS - 1).trimEnd() + "…"
    }
}

/** Downloads widget: running downloads first, then the newest finished ones. */
object DownloadRows {
    const val MAX_ROWS = 4

    enum class Kind { ACTIVE, PAUSED, PENDING, DONE, FAILED }
    data class Row(val id: Long, val title: String, val kind: Kind, val percent: Int, val done: Long, val total: Long, val monogram: String)
    data class Model(val activeCount: Int, val total: Int, val rows: List<Row>)

    /** [items] as the list gives them (newest first). */
    fun build(items: List<DownloadItem>, rows: Int): Model {
        val active = items.filter { it.isActive }
        val rest = items.filterNot { it.isActive }
        val shown = (active + rest).take(rows.coerceIn(0, MAX_ROWS)).map {
            Row(
                it.id, WidgetText.shorten(it.title.ifBlank { "?" }, 60), kindOf(it.status), it.percent, it.downloadedBytes, it.totalBytes,
                WidgetText.monogram(it.title.substringAfterLast('.', "").ifBlank { it.title }),
            )
        }
        return Model(active.size, items.size, shown)
    }

    fun kindOf(status: DownloadStatus): Kind = when (status) {
        DownloadStatus.RUNNING -> Kind.ACTIVE
        DownloadStatus.PAUSED -> Kind.PAUSED
        DownloadStatus.PENDING -> Kind.PENDING
        DownloadStatus.DONE -> Kind.DONE
        DownloadStatus.FAILED -> Kind.FAILED
    }

    /** Rows that show a progress bar. */
    fun hasProgress(row: Row) = row.kind == Kind.ACTIVE || row.kind == Kind.PAUSED || row.kind == Kind.PENDING
}

/** Read aloud widget. A private tab's article never reaches the widget (no title, no site, no controls). */
object ReadAloudCard {
    data class Model(val title: String, val site: String, val playing: Boolean)

    /** Null = nothing to show (idle, finished, private or no engine). */
    fun of(state: ReadAloudState?): Model? {
        state ?: return null
        if (state.articleUrl == null || state.finished || state.private || !state.available) return null
        val title = state.title.ifBlank { WidgetText.hostOf(state.articleUrl) }
        return Model(WidgetText.shorten(title, 80), WidgetText.shorten(state.site, 40), state.speaking)
    }

    /** What the play button does: pause while speaking, otherwise continue. */
    fun toggleIsPause(model: Model?): Boolean = model?.playing == true
}

/** The four buttons of the quick actions widget (see [com.voluene.monobrowser.browser.IncomingIntent]). */
enum class QuickAction { NEW_TAB, PRIVATE_TAB, REOPEN_CLOSED, NEW_NOTE }

/** Which widget kinds exist; used by [WidgetUpdates] to say what to refresh. */
enum class WidgetKind { QUICK, READING, TILES, NOTE, DOWNLOADS, READ_ALOUD }

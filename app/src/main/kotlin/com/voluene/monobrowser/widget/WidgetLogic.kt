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

    /** Header plus vertical padding of the list widgets (reading list, downloads), as in their layouts. */
    const val LIST_CHROME_DP = 40

    /**
     * How many of the rows of the given heights fit under [chromeDp], at least one (when there is any).
     * [heightDp] <= 0 (unknown) gives [fallback].
     */
    fun fitting(heightDp: Int, chromeDp: Int, rowsDp: List<Int>, fallback: Int = 3): Int {
        if (rowsDp.isEmpty()) return 0
        if (heightDp <= 0) return fallback.coerceIn(1, rowsDp.size)
        var left = heightDp - chromeDp
        var n = 0
        for (row in rowsDp) {
            left -= row
            if (left < 0) break
            n++
        }
        return n.coerceAtLeast(1)
    }

    /** The launcher's size of an instance in one orientation, dp (0 = unknown). */
    data class Size(val width: Int, val height: Int)

    /**
     * The sizes of the portrait and landscape home screen from the widget options: portrait is the narrow and TALL one
     * (min width, max height), landscape the wide and low one (max width, min height).
     */
    fun sizes(minWidth: Int, maxWidth: Int, minHeight: Int, maxHeight: Int): Pair<Size, Size> {
        fun or(value: Int, other: Int) = if (value > 0) value else other.coerceAtLeast(0)
        return Size(or(minWidth, maxWidth), or(maxHeight, minHeight)) to Size(or(maxWidth, minWidth), or(minHeight, maxHeight))
    }
}

/** "Read later" widget: newest saved articles. */
object ReadingRows {
    const val MAX_ROWS = 5

    data class Row(val id: String, val title: String, val site: String, val minutes: Int, val monogram: String)
    data class Model(val total: Int, val rows: List<Row>)

    /** [items] newest first (as [com.voluene.monobrowser.reader.ReadingList.items]); at most [rows] shown. */
    /** Height of a row in widget_reading.xml. */
    const val ROW_DP = 34

    fun fit(heightDp: Int): Int = WidgetSizing.fitting(heightDp, WidgetSizing.LIST_CHROME_DP, List(MAX_ROWS) { ROW_DP })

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

    /** Rows of tiles that fit [heightDp] (icon plus label is about 60 dp, plus 16 dp of padding). */
    fun rowsFor(heightDp: Int): Int = WidgetSizing.rows(heightDp, headerDp = 16, rowDp = 60, min = 1, max = MAX_ROWS, fallback = 2)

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

    /** Lines of the title and of the body, and whether the tag line is shown. */
    data class Fit(val titleLines: Int, val bodyLines: Int, val tags: Boolean)

    /** What fits a note widget [heightDp] tall: padding, header and footer take 62 dp, a title line 18, a body line 15. */
    fun fit(heightDp: Int, hasTags: Boolean): Fit {
        val titleLines = if (heightDp >= 180) 2 else 1
        val lines = if (heightDp <= 0) 4 else ((heightDp - 62 - titleLines * 18) / 15).coerceIn(1, 9)
        val tags = hasTags && lines >= 3
        return Fit(titleLines, if (tags) lines - 1 else lines, tags)
    }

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

    /** Row heights in widget_downloads.xml: without and with a progress bar. */
    const val ROW_DP = 34
    const val PROGRESS_ROW_DP = 38

    /** How many of [rows] fit a widget [heightDp] tall. */
    fun fit(heightDp: Int, rows: List<Row>): Int =
        WidgetSizing.fitting(heightDp, WidgetSizing.LIST_CHROME_DP, rows.map { if (hasProgress(it)) PROGRESS_ROW_DP else ROW_DP })

    /** What the widget would show of the running [items]: it is only redrawn when this changes. */
    fun changeKey(items: List<DownloadItem>): String = items.joinToString(";") {
        val progress = if (it.percent >= 0) it.percent.toLong() else it.downloadedBytes shr 18 // unknown size: every 256 KB
        "${it.id}:${it.status}:$progress"
    }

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

    /** Which optional parts fit the width; play and stop are always there. */
    data class Layout(val chip: Boolean, val previous: Boolean, val next: Boolean)

    /** Narrow widgets drop the headphones chip, then "previous", then "next", so the title keeps some room. */
    fun layout(widthDp: Int): Layout {
        val width = if (widthDp <= 0) 250 else widthDp
        return Layout(chip = width >= 300, previous = width >= 250, next = width >= 200)
    }

    /** What the play button does: pause while speaking, otherwise continue. */
    fun toggleIsPause(model: Model?): Boolean = model?.playing == true
}

/** The four buttons of the quick actions widget (see [com.voluene.monobrowser.browser.IncomingIntent]). */
enum class QuickAction { NEW_TAB, PRIVATE_TAB, REOPEN_CLOSED, NEW_NOTE }

/** Which widget kinds exist; used by [WidgetUpdates] to say what to refresh. */
enum class WidgetKind { QUICK, READING, TILES, NOTE, DOWNLOADS, READ_ALOUD }

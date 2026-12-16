package com.voluene.monobrowser.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.View
import android.widget.RemoteViews
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.FaviconPolicy
import com.voluene.monobrowser.browser.IncomingIntent
import com.voluene.monobrowser.browser.InternalPage
import com.voluene.monobrowser.data.TopSite
import com.voluene.monobrowser.settings.AppSettings
import java.io.File
import kotlin.math.roundToInt

/** Builds one instance's views for the launcher's size ([widthDp]/[heightDp], 0 = unknown). */
internal fun interface SizedViews {
    fun build(widthDp: Int, heightDp: Int): RemoteViews
}

/** Builds the RemoteViews of one widget kind from the app's data. Blocking (disk): called on the widgets' background scope. */
internal interface WidgetRenderer {
    /** Reads the data once; the result is then built for every instance and orientation. */
    fun prepare(context: Context, style: WidgetStyle, settings: AppSettings): SizedViews

    companion object {
        fun of(kind: WidgetKind): WidgetRenderer = when (kind) {
            WidgetKind.QUICK -> QuickRenderer
            WidgetKind.READING -> ReadingRenderer
            WidgetKind.TILES -> TilesRenderer
            WidgetKind.NOTE -> NoteRenderer
            WidgetKind.DOWNLOADS -> DownloadsRenderer
            WidgetKind.READ_ALOUD -> ReadAloudRenderer
        }
    }
}

private fun views(context: Context, style: WidgetStyle, kind: WidgetKind) = RemoteViews(context.packageName, style.layout(kind))

private fun RemoteViews.show(id: Int, visible: Boolean) = setViewVisibility(id, if (visible) View.VISIBLE else View.GONE)

internal object QuickRenderer : WidgetRenderer {
    private val cells = listOf(
        R.id.qa_1, R.id.qa_2, R.id.qa_3, R.id.qa_4,
    )

    override fun prepare(context: Context, style: WidgetStyle, settings: AppSettings) = SizedViews { _, _ ->
        val v = views(context, style, WidgetKind.QUICK)
        QuickAction.entries.forEachIndexed { i, action ->
            val cell = cells[i]
            val request = WidgetIntents.request(WidgetKind.QUICK, i)
            v.setOnClickPendingIntent(
                cell,
                when (action) {
                    QuickAction.NEW_TAB -> WidgetIntents.action(context, request, IncomingIntent.ACTION_SEARCH)
                    QuickAction.PRIVATE_TAB -> WidgetIntents.action(context, request, IncomingIntent.ACTION_SEARCH_PRIVATE)
                    QuickAction.REOPEN_CLOSED -> WidgetIntents.action(context, request, IncomingIntent.ACTION_REOPEN_CLOSED)
                    QuickAction.NEW_NOTE -> WidgetIntents.action(context, request, IncomingIntent.ACTION_NEW_NOTE)
                },
            )
        }
        v
    }
}

internal object ReadingRenderer : WidgetRenderer {
    private val rows = listOf(
        listOf(R.id.rd_row_1, R.id.rd_row_1_mono, R.id.rd_row_1_title, R.id.rd_row_1_meta),
        listOf(R.id.rd_row_2, R.id.rd_row_2_mono, R.id.rd_row_2_title, R.id.rd_row_2_meta),
        listOf(R.id.rd_row_3, R.id.rd_row_3_mono, R.id.rd_row_3_title, R.id.rd_row_3_meta),
        listOf(R.id.rd_row_4, R.id.rd_row_4_mono, R.id.rd_row_4_title, R.id.rd_row_4_meta),
        listOf(R.id.rd_row_5, R.id.rd_row_5_mono, R.id.rd_row_5_title, R.id.rd_row_5_meta),
    )

    override fun prepare(context: Context, style: WidgetStyle, settings: AppSettings): SizedViews {
        val (items, total) = WidgetData.readingList(context, ReadingRows.MAX_ROWS)
        return SizedViews { _, height -> build(context, style, ReadingRows.build(items, ReadingRows.fit(height)).copy(total = total)) }
    }

    private fun build(context: Context, style: WidgetStyle, model: ReadingRows.Model): RemoteViews {
        val total = model.total
        val v = views(context, style, WidgetKind.READING)
        v.setTextViewText(R.id.rd_title, style.heading(context.getString(R.string.widget_reading_title)))
        v.setTextViewText(R.id.rd_count, if (total > 0) total.toString() else "")
        v.setOnClickPendingIntent(R.id.rd_header, WidgetIntents.screen(context, WidgetIntents.request(WidgetKind.READING, 0), InternalPage.READING_LIST))
        v.show(R.id.rd_empty, model.rows.isEmpty())
        rows.forEachIndexed { i, ids ->
            val (row, mono, title, meta) = ids
            val data = model.rows.getOrNull(i)
            v.show(row, data != null)
            if (data == null) return@forEachIndexed
            v.setTextViewText(mono, data.monogram)
            v.setTextViewText(title, data.title)
            v.setTextViewText(meta, ReadingRows.meta(data, if (data.minutes > 0) context.getString(R.string.widget_minutes, data.minutes) else "", context.getString(R.string.widget_offline)))
            v.setOnClickPendingIntent(row, WidgetIntents.action(context, WidgetIntents.request(WidgetKind.READING, 1 + i), IncomingIntent.ACTION_OPEN_ARTICLE, data.id))
        }
        return v
    }
}

internal object TilesRenderer : WidgetRenderer {
    private const val CELLS = TileCells.COLUMNS * TileCells.MAX_ROWS
    private val rowIds = listOf(R.id.tl_row_1, R.id.tl_row_2, R.id.tl_row_3)
    private val cell = listOf(
        listOf(R.id.tl_cell_1, R.id.tl_cell_1_mono, R.id.tl_cell_1_fav, R.id.tl_cell_1_label),
        listOf(R.id.tl_cell_2, R.id.tl_cell_2_mono, R.id.tl_cell_2_fav, R.id.tl_cell_2_label),
        listOf(R.id.tl_cell_3, R.id.tl_cell_3_mono, R.id.tl_cell_3_fav, R.id.tl_cell_3_label),
        listOf(R.id.tl_cell_4, R.id.tl_cell_4_mono, R.id.tl_cell_4_fav, R.id.tl_cell_4_label),
        listOf(R.id.tl_cell_5, R.id.tl_cell_5_mono, R.id.tl_cell_5_fav, R.id.tl_cell_5_label),
        listOf(R.id.tl_cell_6, R.id.tl_cell_6_mono, R.id.tl_cell_6_fav, R.id.tl_cell_6_label),
        listOf(R.id.tl_cell_7, R.id.tl_cell_7_mono, R.id.tl_cell_7_fav, R.id.tl_cell_7_label),
        listOf(R.id.tl_cell_8, R.id.tl_cell_8_mono, R.id.tl_cell_8_fav, R.id.tl_cell_8_label),
        listOf(R.id.tl_cell_9, R.id.tl_cell_9_mono, R.id.tl_cell_9_fav, R.id.tl_cell_9_label),
        listOf(R.id.tl_cell_10, R.id.tl_cell_10_mono, R.id.tl_cell_10_fav, R.id.tl_cell_10_label),
        listOf(R.id.tl_cell_11, R.id.tl_cell_11_mono, R.id.tl_cell_11_fav, R.id.tl_cell_11_label),
        listOf(R.id.tl_cell_12, R.id.tl_cell_12_mono, R.id.tl_cell_12_fav, R.id.tl_cell_12_label),
    )

    /** The favicon ImageView is 24 dp. */
    private const val ICON_DP = 24

    override fun prepare(context: Context, style: WidgetStyle, settings: AppSettings): SizedViews {
        val sites = WidgetData.topSites(context, settings, CELLS)
        // Decoded once and shared by both orientations (RemoteViews sends an identical bitmap once).
        val icons = HashMap<String, Bitmap?>()
        val favicons = File(context.filesDir, "favicons")
        val maxPx = (ICON_DP * context.resources.displayMetrics.density).roundToInt().coerceAtMost(MAX_ICON_PX)
        fun icon(host: String) = icons.getOrPut(host) {
            FaviconPolicy.fileName(host)?.let { File(favicons, it) }?.takeIf { it.isFile }?.let { decode(it, maxPx) }
        }
        return SizedViews { _, height -> build(context, style, sites, TileCells.rowsFor(height), ::icon) }
    }

    private const val MAX_ICON_PX = 72

    /** The icon no larger than [maxPx] on its longer side: the whole widget goes through one Binder transaction. */
    private fun decode(file: File, maxPx: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
        val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val longest = maxOf(decoded.width, decoded.height)
        if (longest <= maxPx) decoded
        else Bitmap.createScaledBitmap(decoded, (decoded.width * maxPx / longest).coerceAtLeast(1), (decoded.height * maxPx / longest).coerceAtLeast(1), true)
    }.getOrNull()

    private fun build(context: Context, style: WidgetStyle, sites: List<TopSite>, rows: Int, iconOf: (String) -> Bitmap?): RemoteViews {
        val capacity = rows * TileCells.COLUMNS
        val cells = TileCells.build(sites, capacity)
        val v = views(context, style, WidgetKind.TILES)
        rowIds.forEachIndexed { r, id -> v.show(id, r < rows) }
        repeat(CELLS) { i ->
            val (id, mono, fav, label) = cell[i]
            val data = cells.getOrNull(i)
            // Cells of a visible row without a tile stay empty; rows that do not fit are hidden above.
            v.setViewVisibility(id, if (data != null) View.VISIBLE else View.INVISIBLE)
            if (data == null) return@repeat
            when (data) {
                is TileCells.Cell.Site -> {
                    val icon = iconOf(data.host)
                    if (icon != null) {
                        v.setImageViewBitmap(fav, icon)
                        v.show(fav, true)
                        v.setTextViewText(mono, "")
                    } else {
                        v.show(fav, false)
                        v.setTextViewText(mono, data.monogram)
                    }
                    v.setTextViewText(label, data.label)
                    v.setOnClickPendingIntent(id, WidgetIntents.view(context, WidgetIntents.request(WidgetKind.TILES, i), data.url))
                }
                TileCells.Cell.Add -> {
                    v.show(fav, false)
                    v.setTextViewText(mono, "+")
                    v.setTextViewText(label, context.getString(R.string.widget_tiles_add))
                    v.setOnClickPendingIntent(id, WidgetIntents.action(context, WidgetIntents.request(WidgetKind.TILES, i), IncomingIntent.ACTION_SEARCH))
                }
            }
        }
        return v
    }
}

internal object NoteRenderer : WidgetRenderer {
    override fun prepare(context: Context, style: WidgetStyle, settings: AppSettings): SizedViews {
        val note = WidgetData.latestNote(context)
        return SizedViews { _, height -> build(context, style, note, height) }
    }

    private fun build(context: Context, style: WidgetStyle, note: NoteCard.Model?, heightDp: Int): RemoteViews {
        val v = views(context, style, WidgetKind.NOTE)
        v.setTextViewText(R.id.nt_title_bar, style.heading(context.getString(R.string.widget_note_title)))
        v.setOnClickPendingIntent(R.id.nt_header, WidgetIntents.screen(context, WidgetIntents.request(WidgetKind.NOTE, 0), InternalPage.NOTES))
        v.setOnClickPendingIntent(R.id.nt_new, WidgetIntents.action(context, WidgetIntents.request(WidgetKind.NOTE, 1), IncomingIntent.ACTION_NEW_NOTE))
        if (note == null) {
            v.show(R.id.nt_title, false)
            v.show(R.id.nt_text, false)
            v.show(R.id.nt_tags, false)
            v.show(R.id.nt_empty, true)
            v.setTextViewText(R.id.nt_edited, "")
            v.setOnClickPendingIntent(R.id.nt_body, WidgetIntents.action(context, WidgetIntents.request(WidgetKind.NOTE, 2), IncomingIntent.ACTION_NEW_NOTE))
            return v
        }
        val fit = NoteCard.fit(heightDp, note.tags.isNotEmpty())
        v.setInt(R.id.nt_title, "setMaxLines", fit.titleLines)
        v.show(R.id.nt_empty, false)
        v.show(R.id.nt_title, true)
        v.setTextViewText(R.id.nt_title, note.title)
        v.show(R.id.nt_text, note.body.isNotBlank())
        v.setTextViewText(R.id.nt_text, note.body)
        v.setInt(R.id.nt_text, "setMaxLines", fit.bodyLines)
        v.show(R.id.nt_tags, fit.tags)
        v.setTextViewText(R.id.nt_tags, note.tags.joinToString(" ") { "#$it" })
        val ago = DateUtils.getRelativeTimeSpanString(note.modified, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE)
        v.setTextViewText(R.id.nt_edited, context.getString(R.string.widget_note_edited, ago))
        v.setOnClickPendingIntent(R.id.nt_body, WidgetIntents.action(context, WidgetIntents.request(WidgetKind.NOTE, 2), IncomingIntent.ACTION_OPEN_NOTE, note.id))
        return v
    }
}

internal object DownloadsRenderer : WidgetRenderer {
    private class RowIds(val row: Int, val mono: Int, val title: Int, val meta: Int, val bar: Int)
    private val rows = listOf(
        RowIds(R.id.dl_row_1, R.id.dl_row_1_mono, R.id.dl_row_1_title, R.id.dl_row_1_meta, R.id.dl_row_1_bar),
        RowIds(R.id.dl_row_2, R.id.dl_row_2_mono, R.id.dl_row_2_title, R.id.dl_row_2_meta, R.id.dl_row_2_bar),
        RowIds(R.id.dl_row_3, R.id.dl_row_3_mono, R.id.dl_row_3_title, R.id.dl_row_3_meta, R.id.dl_row_3_bar),
        RowIds(R.id.dl_row_4, R.id.dl_row_4_mono, R.id.dl_row_4_title, R.id.dl_row_4_meta, R.id.dl_row_4_bar),
    )

    override fun prepare(context: Context, style: WidgetStyle, settings: AppSettings): SizedViews {
        val all = DownloadRows.build(WidgetData.downloads(context), DownloadRows.MAX_ROWS)
        return SizedViews { _, height -> build(context, style, all.copy(rows = all.rows.take(DownloadRows.fit(height, all.rows)))) }
    }

    private fun build(context: Context, style: WidgetStyle, model: DownloadRows.Model): RemoteViews {
        val v = views(context, style, WidgetKind.DOWNLOADS)
        v.setTextViewText(R.id.dl_title, style.heading(context.getString(R.string.widget_downloads_title)))
        v.setTextViewText(R.id.dl_count, if (model.total > 0) model.total.toString() else "")
        v.setOnClickPendingIntent(R.id.dl_header, WidgetIntents.screen(context, WidgetIntents.request(WidgetKind.DOWNLOADS, 0), InternalPage.DOWNLOADS))
        v.show(R.id.dl_empty, model.rows.isEmpty())
        rows.forEachIndexed { i, ids ->
            val data = model.rows.getOrNull(i)
            v.show(ids.row, data != null)
            if (data == null) return@forEachIndexed
            v.setTextViewText(ids.mono, data.monogram)
            v.setTextViewText(ids.title, data.title)
            v.setTextViewText(ids.meta, meta(context, data))
            val progress = DownloadRows.hasProgress(data)
            v.show(ids.bar, progress)
            if (progress) v.setProgressBar(ids.bar, 100, data.percent.coerceAtLeast(0), data.percent < 0)
            val request = WidgetIntents.request(WidgetKind.DOWNLOADS, 1 + i)
            v.setOnClickPendingIntent(
                ids.row,
                if (data.kind == DownloadRows.Kind.DONE) WidgetIntents.openDownload(context, request, data.id)
                else WidgetIntents.screen(context, request, InternalPage.DOWNLOADS),
            )
        }
        return v
    }

    private fun meta(context: Context, row: DownloadRows.Row): String {
        fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes.coerceAtLeast(0))
        val sizes = when {
            row.total > 0 && DownloadRows.hasProgress(row) ->
                context.getString(R.string.widget_download_progress, size(row.done), size(row.total), row.percent.coerceAtLeast(0))
            DownloadRows.hasProgress(row) -> context.getString(R.string.widget_download_progress_unknown, size(row.done))
            else -> size(if (row.total > 0) row.total else row.done)
        }
        return when (row.kind) {
            DownloadRows.Kind.PAUSED -> context.getString(R.string.widget_download_paused, sizes)
            DownloadRows.Kind.PENDING -> context.getString(R.string.widget_download_waiting)
            DownloadRows.Kind.FAILED -> context.getString(R.string.widget_download_failed)
            else -> sizes
        }
    }
}

internal object ReadAloudRenderer : WidgetRenderer {
    override fun prepare(context: Context, style: WidgetStyle, settings: AppSettings): SizedViews {
        val card = ReadAloudCard.of(WidgetData.readAloud(context))
        return SizedViews { width, _ -> build(context, style, card, ReadAloudCard.layout(width)) }
    }

    private fun build(context: Context, style: WidgetStyle, card: ReadAloudCard.Model?, fit: ReadAloudCard.Layout): RemoteViews {
        val v = views(context, style, WidgetKind.READ_ALOUD)
        v.setTextViewText(R.id.ra_title, card?.title ?: context.getString(R.string.widget_readaloud_idle))
        v.setTextViewText(R.id.ra_meta, if (card != null) card.site else context.getString(R.string.widget_readaloud_idle_hint))
        v.setOnClickPendingIntent(R.id.ra_info, WidgetIntents.launch(context, WidgetIntents.request(WidgetKind.READ_ALOUD, 0)))
        // Controls only while there is something to control; they act on the player of this process.
        v.show(R.id.ra_chip, fit.chip)
        v.show(R.id.ra_prev, card != null && fit.previous)
        v.show(R.id.ra_play, card != null)
        v.show(R.id.ra_next, card != null && fit.next)
        v.show(R.id.ra_stop, card != null)
        if (card != null) {
            val pause = ReadAloudCard.toggleIsPause(card)
            v.setImageViewResource(R.id.ra_play, if (pause) R.drawable.ic_wd_pause else R.drawable.ic_wd_play)
            v.setContentDescription(R.id.ra_play, context.getString(if (pause) R.string.widget_readaloud_pause else R.string.widget_readaloud_play))
            v.setOnClickPendingIntent(R.id.ra_prev, WidgetIntents.control(context, WidgetIntents.request(WidgetKind.READ_ALOUD, 1), WidgetActionReceiver.PREVIOUS))
            v.setOnClickPendingIntent(R.id.ra_play, WidgetIntents.control(context, WidgetIntents.request(WidgetKind.READ_ALOUD, 2), WidgetActionReceiver.TOGGLE))
            v.setOnClickPendingIntent(R.id.ra_next, WidgetIntents.control(context, WidgetIntents.request(WidgetKind.READ_ALOUD, 3), WidgetActionReceiver.NEXT))
            v.setOnClickPendingIntent(R.id.ra_stop, WidgetIntents.control(context, WidgetIntents.request(WidgetKind.READ_ALOUD, 4), WidgetActionReceiver.STOP))
        }
        return v
    }
}

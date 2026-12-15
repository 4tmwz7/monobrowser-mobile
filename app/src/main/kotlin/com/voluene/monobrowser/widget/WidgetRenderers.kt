package com.voluene.monobrowser.widget

import android.content.Context
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.View
import android.widget.RemoteViews
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.FaviconPolicy
import com.voluene.monobrowser.browser.IncomingIntent
import com.voluene.monobrowser.browser.InternalPage
import com.voluene.monobrowser.download.DownloadRepository
import java.io.File

/** Builds the RemoteViews of one widget kind from the app's data. Blocking (disk): called on the widgets' background scope. */
internal interface WidgetRenderer {
    /** [widthDp]/[heightDp]: the launcher's size for this instance (0 = unknown). */
    fun render(context: Context, style: WidgetStyle, settings: com.voluene.monobrowser.settings.AppSettings, widthDp: Int, heightDp: Int): RemoteViews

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

private fun views(context: Context, layout: Int) = RemoteViews(context.packageName, layout)

private fun RemoteViews.show(id: Int, visible: Boolean) = setViewVisibility(id, if (visible) View.VISIBLE else View.GONE)

internal object QuickRenderer : WidgetRenderer {
    private val cells = listOf(
        Triple(R.id.qa_1, R.id.qa_1_chip, R.id.qa_1_icon) to R.id.qa_1_label,
        Triple(R.id.qa_2, R.id.qa_2_chip, R.id.qa_2_icon) to R.id.qa_2_label,
        Triple(R.id.qa_3, R.id.qa_3_chip, R.id.qa_3_icon) to R.id.qa_3_label,
        Triple(R.id.qa_4, R.id.qa_4_chip, R.id.qa_4_icon) to R.id.qa_4_label,
    )

    override fun render(context: Context, style: WidgetStyle, settings: com.voluene.monobrowser.settings.AppSettings, widthDp: Int, heightDp: Int): RemoteViews {
        val v = views(context, R.layout.widget_quick)
        style.background(v, android.R.id.background)
        QuickAction.entries.forEachIndexed { i, action ->
            val (ids, label) = cells[i]
            val (cell, chip, icon) = ids
            style.chip(v, chip)
            style.icon(v, icon, WidgetRole.FG)
            style.text(v, label, WidgetRole.FG)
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
        return v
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

    override fun render(context: Context, style: WidgetStyle, settings: com.voluene.monobrowser.settings.AppSettings, widthDp: Int, heightDp: Int): RemoteViews {
        val fit = WidgetSizing.rows(heightDp, headerDp = 26 + 16, rowDp = 36, min = 1, max = ReadingRows.MAX_ROWS, fallback = 3)
        val (items, total) = WidgetData.readingList(context, fit)
        val model = ReadingRows.build(items, fit).copy(total = total)
        val v = views(context, R.layout.widget_reading)
        style.background(v, android.R.id.background)
        style.icon(v, R.id.rd_header_icon, WidgetRole.FG)
        v.setTextViewText(R.id.rd_title, style.heading(context.getString(R.string.widget_reading_title)))
        style.text(v, R.id.rd_title, WidgetRole.FG)
        v.setTextViewText(R.id.rd_count, if (total > 0) total.toString() else "")
        style.text(v, R.id.rd_count, WidgetRole.MUTED)
        style.text(v, R.id.rd_empty, WidgetRole.MUTED)
        v.setOnClickPendingIntent(R.id.rd_header, WidgetIntents.screen(context, WidgetIntents.request(WidgetKind.READING, 0), InternalPage.READING_LIST))
        v.show(R.id.rd_empty, model.rows.isEmpty())
        rows.forEachIndexed { i, ids ->
            val (row, mono, title, meta) = ids
            val data = model.rows.getOrNull(i)
            v.show(row, data != null)
            if (data == null) return@forEachIndexed
            style.chip(v, mono)
            style.text(v, mono, WidgetRole.FG)
            style.text(v, title, WidgetRole.FG)
            style.text(v, meta, WidgetRole.MUTED)
            v.setTextViewText(mono, data.monogram)
            v.setTextViewText(title, data.title)
            v.setTextViewText(meta, ReadingRows.meta(data, context.getString(R.string.widget_minutes, data.minutes), context.getString(R.string.widget_offline)))
            v.setOnClickPendingIntent(row, WidgetIntents.action(context, WidgetIntents.request(WidgetKind.READING, 1 + i), IncomingIntent.ACTION_OPEN_ARTICLE, data.id))
        }
        return v
    }
}

internal object TilesRenderer : WidgetRenderer {
    private const val CELLS = TileCells.COLUMNS * TileCells.MAX_ROWS
    private val rowIds = listOf(R.id.tl_row_1, R.id.tl_row_2, R.id.tl_row_3)
    private val cell = listOf(
        intArrayOf(R.id.tl_cell_1, R.id.tl_cell_1_chip, R.id.tl_cell_1_mono, R.id.tl_cell_1_fav, R.id.tl_cell_1_label),
        intArrayOf(R.id.tl_cell_2, R.id.tl_cell_2_chip, R.id.tl_cell_2_mono, R.id.tl_cell_2_fav, R.id.tl_cell_2_label),
        intArrayOf(R.id.tl_cell_3, R.id.tl_cell_3_chip, R.id.tl_cell_3_mono, R.id.tl_cell_3_fav, R.id.tl_cell_3_label),
        intArrayOf(R.id.tl_cell_4, R.id.tl_cell_4_chip, R.id.tl_cell_4_mono, R.id.tl_cell_4_fav, R.id.tl_cell_4_label),
        intArrayOf(R.id.tl_cell_5, R.id.tl_cell_5_chip, R.id.tl_cell_5_mono, R.id.tl_cell_5_fav, R.id.tl_cell_5_label),
        intArrayOf(R.id.tl_cell_6, R.id.tl_cell_6_chip, R.id.tl_cell_6_mono, R.id.tl_cell_6_fav, R.id.tl_cell_6_label),
        intArrayOf(R.id.tl_cell_7, R.id.tl_cell_7_chip, R.id.tl_cell_7_mono, R.id.tl_cell_7_fav, R.id.tl_cell_7_label),
        intArrayOf(R.id.tl_cell_8, R.id.tl_cell_8_chip, R.id.tl_cell_8_mono, R.id.tl_cell_8_fav, R.id.tl_cell_8_label),
        intArrayOf(R.id.tl_cell_9, R.id.tl_cell_9_chip, R.id.tl_cell_9_mono, R.id.tl_cell_9_fav, R.id.tl_cell_9_label),
        intArrayOf(R.id.tl_cell_10, R.id.tl_cell_10_chip, R.id.tl_cell_10_mono, R.id.tl_cell_10_fav, R.id.tl_cell_10_label),
        intArrayOf(R.id.tl_cell_11, R.id.tl_cell_11_chip, R.id.tl_cell_11_mono, R.id.tl_cell_11_fav, R.id.tl_cell_11_label),
        intArrayOf(R.id.tl_cell_12, R.id.tl_cell_12_chip, R.id.tl_cell_12_mono, R.id.tl_cell_12_fav, R.id.tl_cell_12_label),
    )

    override fun render(context: Context, style: WidgetStyle, settings: com.voluene.monobrowser.settings.AppSettings, widthDp: Int, heightDp: Int): RemoteViews {
        val rows = TileCells.rowsFor(heightDp)
        val capacity = rows * TileCells.COLUMNS
        val cells = TileCells.build(WidgetData.topSites(context, settings, capacity), capacity)
        val v = views(context, R.layout.widget_tiles)
        style.background(v, android.R.id.background)
        rowIds.forEachIndexed { r, id -> v.show(id, r < rows) }
        val favicons = File(context.filesDir, "favicons")
        repeat(CELLS) { i ->
            val (id, chip, mono, fav, label) = cell[i].let { listOf(it[0], it[1], it[2], it[3], it[4]) }
            val data = cells.getOrNull(i)
            // Cells of a visible row without a tile stay empty; rows that do not fit are hidden above.
            v.setViewVisibility(id, if (data != null) View.VISIBLE else View.INVISIBLE)
            if (data == null) return@repeat
            style.chip(v, chip)
            style.text(v, mono, WidgetRole.FG)
            style.text(v, label, WidgetRole.FG)
            when (data) {
                is TileCells.Cell.Site -> {
                    val icon = FaviconPolicy.fileName(data.host)?.let { File(favicons, it) }?.takeIf { it.isFile }
                        ?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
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
    override fun render(context: Context, style: WidgetStyle, settings: com.voluene.monobrowser.settings.AppSettings, widthDp: Int, heightDp: Int): RemoteViews {
        val note = WidgetData.latestNote(context)
        val v = views(context, R.layout.widget_note)
        style.background(v, android.R.id.background)
        style.icon(v, R.id.nt_header_icon, WidgetRole.FG)
        v.setTextViewText(R.id.nt_title_bar, style.heading(context.getString(R.string.widget_note_title)))
        style.text(v, R.id.nt_title_bar, WidgetRole.FG)
        style.button(v, R.id.nt_new)
        style.icon(v, R.id.nt_new_icon, WidgetRole.ON_ACCENT)
        style.text(v, R.id.nt_title, WidgetRole.FG)
        style.text(v, R.id.nt_text, WidgetRole.FG)
        style.text(v, R.id.nt_tags, WidgetRole.MUTED)
        style.text(v, R.id.nt_empty, WidgetRole.MUTED)
        style.text(v, R.id.nt_edited, WidgetRole.MUTED)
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
        // Lines left for the text: height minus header, title (2 lines at most) and footer, at 15 dp a line.
        val lines = if (heightDp <= 0) 4 else ((heightDp - 32 - 24 - 34 - 14) / 15).coerceIn(1, 7)
        v.show(R.id.nt_empty, false)
        v.show(R.id.nt_title, true)
        v.setTextViewText(R.id.nt_title, note.title)
        v.show(R.id.nt_text, note.body.isNotBlank())
        v.setTextViewText(R.id.nt_text, note.body)
        v.setInt(R.id.nt_text, "setMaxLines", lines)
        v.show(R.id.nt_tags, note.tags.isNotEmpty() && lines >= 3)
        v.setTextViewText(R.id.nt_tags, note.tags.joinToString(" ") { "#$it" })
        val ago = DateUtils.getRelativeTimeSpanString(note.modified, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE)
        v.setTextViewText(R.id.nt_edited, context.getString(R.string.widget_note_edited, ago))
        v.setOnClickPendingIntent(R.id.nt_body, WidgetIntents.action(context, WidgetIntents.request(WidgetKind.NOTE, 2), IncomingIntent.ACTION_OPEN_NOTE, note.id))
        return v
    }
}

internal object DownloadsRenderer : WidgetRenderer {
    private class RowIds(val row: Int, val mono: Int, val title: Int, val meta: Int, val barM: Int, val barO: Int)
    private val rows = listOf(
        RowIds(R.id.dl_row_1, R.id.dl_row_1_mono, R.id.dl_row_1_title, R.id.dl_row_1_meta, R.id.dl_row_1_bar_m, R.id.dl_row_1_bar_o),
        RowIds(R.id.dl_row_2, R.id.dl_row_2_mono, R.id.dl_row_2_title, R.id.dl_row_2_meta, R.id.dl_row_2_bar_m, R.id.dl_row_2_bar_o),
        RowIds(R.id.dl_row_3, R.id.dl_row_3_mono, R.id.dl_row_3_title, R.id.dl_row_3_meta, R.id.dl_row_3_bar_m, R.id.dl_row_3_bar_o),
        RowIds(R.id.dl_row_4, R.id.dl_row_4_mono, R.id.dl_row_4_title, R.id.dl_row_4_meta, R.id.dl_row_4_bar_m, R.id.dl_row_4_bar_o),
    )

    override fun render(context: Context, style: WidgetStyle, settings: com.voluene.monobrowser.settings.AppSettings, widthDp: Int, heightDp: Int): RemoteViews {
        val fit = WidgetSizing.rows(heightDp, headerDp = 26 + 16, rowDp = 42, min = 1, max = DownloadRows.MAX_ROWS, fallback = 3)
        val model = DownloadRows.build(WidgetData.downloads(context), fit)
        val repo = DownloadRepository(context)
        val v = views(context, R.layout.widget_downloads)
        style.background(v, android.R.id.background)
        style.icon(v, R.id.dl_header_icon, WidgetRole.FG)
        v.setTextViewText(R.id.dl_title, style.heading(context.getString(R.string.widget_downloads_title)))
        style.text(v, R.id.dl_title, WidgetRole.FG)
        v.setTextViewText(R.id.dl_count, if (model.total > 0) model.total.toString() else "")
        style.text(v, R.id.dl_count, WidgetRole.MUTED)
        style.text(v, R.id.dl_empty, WidgetRole.MUTED)
        v.setOnClickPendingIntent(R.id.dl_header, WidgetIntents.screen(context, WidgetIntents.request(WidgetKind.DOWNLOADS, 0), InternalPage.DOWNLOADS))
        v.show(R.id.dl_empty, model.rows.isEmpty())
        rows.forEachIndexed { i, ids ->
            val data = model.rows.getOrNull(i)
            v.show(ids.row, data != null)
            if (data == null) return@forEachIndexed
            style.chip(v, ids.mono)
            style.text(v, ids.mono, WidgetRole.FG)
            style.text(v, ids.title, WidgetRole.FG)
            style.text(v, ids.meta, WidgetRole.MUTED)
            v.setTextViewText(ids.mono, data.monogram)
            v.setTextViewText(ids.title, data.title)
            v.setTextViewText(ids.meta, meta(context, data))
            val progress = DownloadRows.hasProgress(data)
            style.bar(v, ids.barM, ids.barO, progress)
            if (progress) {
                v.setProgressBar(ids.barM, 100, data.percent.coerceAtLeast(0), data.percent < 0)
                v.setProgressBar(ids.barO, 100, data.percent.coerceAtLeast(0), data.percent < 0)
            }
            val request = WidgetIntents.request(WidgetKind.DOWNLOADS, 1 + i)
            val open = if (data.kind == DownloadRows.Kind.DONE) runCatching { repo.openIntent(data.id) }.getOrNull() else null
            v.setOnClickPendingIntent(
                ids.row,
                if (open != null) WidgetIntents.raw(context, request, open) else WidgetIntents.screen(context, request, InternalPage.DOWNLOADS),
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
    override fun render(context: Context, style: WidgetStyle, settings: com.voluene.monobrowser.settings.AppSettings, widthDp: Int, heightDp: Int): RemoteViews {
        val card = ReadAloudCard.of(WidgetData.readAloud(context))
        val v = views(context, R.layout.widget_readaloud)
        style.background(v, android.R.id.background)
        style.chip(v, R.id.ra_chip)
        style.icon(v, R.id.ra_icon, WidgetRole.FG)
        style.text(v, R.id.ra_title, WidgetRole.FG)
        style.text(v, R.id.ra_meta, WidgetRole.MUTED)
        listOf(R.id.ra_prev, R.id.ra_next, R.id.ra_stop).forEach { style.icon(v, it, WidgetRole.FG) }
        style.button(v, R.id.ra_play)
        style.icon(v, R.id.ra_play, WidgetRole.ON_ACCENT)
        v.setTextViewText(R.id.ra_title, card?.title ?: context.getString(R.string.widget_readaloud_idle))
        v.setTextViewText(R.id.ra_meta, if (card != null) card.site else context.getString(R.string.widget_readaloud_idle_hint))
        v.setOnClickPendingIntent(R.id.ra_info, WidgetIntents.launch(context, WidgetIntents.request(WidgetKind.READ_ALOUD, 0)))
        // Controls only while there is something to control; they act on the player of this process.
        listOf(R.id.ra_prev, R.id.ra_play, R.id.ra_next, R.id.ra_stop).forEach { v.show(it, card != null) }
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

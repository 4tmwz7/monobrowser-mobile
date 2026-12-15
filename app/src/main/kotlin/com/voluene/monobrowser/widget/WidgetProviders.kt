package com.voluene.monobrowser.widget

import android.app.DownloadManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle

/**
 * Base of the home screen widgets: draws from the app's data on the widgets' background scope (the receiver is released
 * with goAsync) and again when the launcher resizes the widget. New data arrives through [WidgetUpdates].
 */
abstract class BaseWidgetProvider(private val kind: WidgetKind) : android.appwidget.AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = draw(context, ids)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) = draw(context, intArrayOf(id))

    protected fun draw(context: Context, ids: IntArray) {
        val pending = goAsync()
        val app = context.applicationContext
        WidgetUpdates.async {
            try {
                WidgetUpdates.render(app, kind, ids)
            } finally {
                pending.finish()
            }
        }
    }
}

/** See [BaseWidgetProvider]. */
class QuickWidgetProvider : BaseWidgetProvider(WidgetKind.QUICK)

/** See [BaseWidgetProvider]. */
class ReadingWidgetProvider : BaseWidgetProvider(WidgetKind.READING)

/** See [BaseWidgetProvider]. */
class TilesWidgetProvider : BaseWidgetProvider(WidgetKind.TILES)

/** See [BaseWidgetProvider]. */
class NoteWidgetProvider : BaseWidgetProvider(WidgetKind.NOTE)

/**
 * See [BaseWidgetProvider]. Also told by the system when one of the app's downloads finishes: without the notification
 * permission there is no progress service, and the process may be gone.
 */
class DownloadsWidgetProvider : BaseWidgetProvider(WidgetKind.DOWNLOADS) {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return super.onReceive(context, intent)
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, DownloadsWidgetProvider::class.java))
        if (ids.isNotEmpty()) draw(context, ids)
    }
}

/** See [BaseWidgetProvider]. */
class ReadAloudWidgetProvider : BaseWidgetProvider(WidgetKind.READ_ALOUD)

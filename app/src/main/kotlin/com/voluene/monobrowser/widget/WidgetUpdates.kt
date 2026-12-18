package com.voluene.monobrowser.widget

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.widget.RemoteViews
import com.voluene.monobrowser.reader.ReadAloudState
import com.voluene.monobrowser.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * The one place that pushes data to the home screen widgets (nothing is polled: `updatePeriodMillis` is 0, no telemetry, no
 * network). The data code only calls [refresh] (one line); [attach] and [watchReadAloud] hook the in-app flows once.
 * Refreshes of a kind arriving close together become one render, and nothing is read from disk when no widget of that kind
 * is on a home screen.
 */
object WidgetUpdates {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queued = ConcurrentHashMap.newKeySet<WidgetKind>()
    private const val COALESCE_MS = 250L
    private const val INITIAL_REFRESH_DELAY_MS = 1_500L
    private const val HISTORY_MS = 60_000L
    private val locks: Map<WidgetKind, Any> = WidgetKind.entries.associateWith { Any() }

    /** The settings in memory: newer than `settings.json`, which is written in the background. */
    @Volatile private var latestSettings: AppSettings? = null

    private val providers: Map<WidgetKind, Class<*>> = mapOf(
        WidgetKind.QUICK to QuickWidgetProvider::class.java,
        WidgetKind.READING to ReadingWidgetProvider::class.java,
        WidgetKind.TILES to TilesWidgetProvider::class.java,
        WidgetKind.NOTE to NoteWidgetProvider::class.java,
        WidgetKind.DOWNLOADS to DownloadsWidgetProvider::class.java,
        WidgetKind.READ_ALOUD to ReadAloudWidgetProvider::class.java,
    )

    /** Asks for new content of [kinds] (all kinds when none given). Safe from any thread; cheap without widgets. */
    fun refresh(context: Context, vararg kinds: WidgetKind) {
        val app = context.applicationContext
        for (kind in kinds.ifEmpty { WidgetKind.entries.toTypedArray() }) {
            if (!queued.add(kind)) continue
            scope.launch {
                delay(COALESCE_MS)
                queued.remove(kind)
                runCatching { renderAll(app, kind) }
            }
        }
    }

    /**
     * Renders [kinds] before returning (blocking), for when the process may end right after: cleared history, Exit, a
     * button of a widget whose player is gone.
     */
    fun renderNow(context: Context, vararg kinds: WidgetKind) {
        val app = context.applicationContext
        for (kind in kinds) runCatching { renderAll(app, kind) }
    }

    /**
     * Renders [kind] for [ids] now (blocking, off the main thread): the provider's onUpdate. One render of a kind at a
     * time, so a render that read the data before a change never lands after the one that read it later.
     */
    internal fun render(context: Context, kind: WidgetKind, ids: IntArray) {
        if (ids.isEmpty()) return
        synchronized(locks.getValue(kind)) {
            val manager = AppWidgetManager.getInstance(context)
            val settings = latestSettings ?: WidgetData.settings(context)
            val style = WidgetStyle(settings.uiStyle, settings.cornerRounding > 0)
            val views = WidgetRenderer.of(kind).prepare(context, style, settings)
            for (id in ids) {
                runCatching { manager.updateAppWidget(id, sized(manager.getAppWidgetOptions(id), views)) }
            }
        }
    }

    /** Both orientations when the launcher's sizes differ (it picks one itself, also after a rotation). */
    private fun sized(options: Bundle, views: SizedViews): RemoteViews {
        val (portrait, landscape) = WidgetSizing.sizes(
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0),
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0),
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0),
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0),
        )
        val upright = views.build(portrait.width, portrait.height)
        return if (portrait == landscape) upright else RemoteViews(views.build(landscape.width, landscape.height), upright)
    }

    private fun renderAll(context: Context, kind: WidgetKind) {
        val provider = providers[kind] ?: return
        val ids = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, provider))
        render(context, kind, ids)
    }

    /** Runs [block] on the widgets' background scope (the providers' onUpdate: the receiver may not block the main thread). */
    internal fun async(block: suspend () -> Unit) {
        scope.launch { runCatching { block() } }
    }

    /**
     * Hooks the app's data once (called by the TabManager after the first frame): saved articles, notes, the pinned /
     * hidden start page sites, the history (most visited sites) and the UI style. Schedules a delayed initial refresh so
     * widget IPC / disk reads do not compete with first WebView and adblock startup.
     */
    @OptIn(FlowPreview::class)
    fun attach(
        app: Application,
        appScope: CoroutineScope,
        readingList: Flow<*>,
        notes: Flow<*>,
        settings: Flow<AppSettings>,
        historyRevision: Flow<Int>,
    ) {
        scope.launch {
            delay(INITIAL_REFRESH_DELAY_MS)
            refresh(app)
        }
        appScope.launch { readingList.drop(1).collect { refresh(app, WidgetKind.READING) } }
        // A note file is written about half a second after the last keystroke.
        appScope.launch { notes.drop(1).debounce(900).collect { refresh(app, WidgetKind.NOTE) } }
        appScope.launch {
            settings.onEach { latestSettings = it }.map { it.uiStyle to (it.cornerRounding > 0) }.distinctUntilChanged().drop(1)
                .collect { refresh(app) }
        }
        appScope.launch {
            settings.map { it.pinnedSites to it.hiddenTopSites }.distinctUntilChanged().drop(1).collect { refresh(app, WidgetKind.TILES) }
        }
        // Visits change the most visited sites slowly: once a minute at most.
        // (Clearing the history does not wait: see [renderNow].) Not a debounce: browsing on would put it off for ever.
        appScope.launch {
            historyRevision.drop(1).conflate().collect {
                delay(HISTORY_MS)
                refresh(app, WidgetKind.TILES)
            }
        }
    }

    /** Hooks the player (MonoApp, when read aloud is first created): the widget follows play / pause / stop and the article. */
    fun watchReadAloud(app: Application, state: Flow<ReadAloudState>) {
        scope.launch {
            state.map { ReadAloudCard.of(it) }.distinctUntilChanged().collect { refresh(app, WidgetKind.READ_ALOUD) }
        }
    }
}

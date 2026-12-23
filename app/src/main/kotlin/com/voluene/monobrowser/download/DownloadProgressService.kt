package com.voluene.monobrowser.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.text.format.Formatter
import com.voluene.monobrowser.MainActivity
import com.voluene.monobrowser.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Running downloads in one ongoing notification with a progress bar and the percentage. On Android 16+ it is a
 * Live Update (promoted ongoing notification, percentage as its status chip), which One UI shows in the Now Bar
 * and on the lock screen. It also keeps the app's own downloads ([DownloadEngine]) running in the background, with
 * Pause / Resume actions for them. Polls the [DownloadRepository] once a second while something downloads and stops
 * when nothing does. When the app may not post notifications, the system's own download notification is used instead
 * (see [ownNotification]).
 *
 * Android 15+ gives `dataSync` services six hours a day: when they are used up ([onTimeout]), or when every download has
 * been paused for a while, the service ends. The system's downloads go on without it; the app's own go on as long as the
 * process lives and are picked up again at the next start ([DownloadEngine.resumeInterrupted]).
 */
class DownloadProgressService : Service() {
    private val scope = MainScope()
    private val repository by lazy { DownloadRepository(this) }
    private var foreground = false
    /** startForeground was refused: the service is stopping. */
    private var refused = false
    private var lastSummary: DownloadProgress.Summary? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.downloads_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        scope.launch {
            while (isActive) {
                followDownloads()
                if (wake.tryReceive().isSuccess) continue // asked again during the last look
                com.voluene.monobrowser.widget.WidgetUpdates.refresh(this@DownloadProgressService, com.voluene.monobrowser.widget.WidgetKind.DOWNLOADS) // finished
                stopForeground(STOP_FOREGROUND_REMOVE)
                foreground = false
                // A download started just now asked for the service again: its start keeps it alive, so follow that one.
                if (stopSelfResult(lastStartId)) break
                wake.receive()
            }
        }
    }

    /** Shows the running downloads until there are none left (or all have been paused for [PAUSED_MAX_MS]). */
    private suspend fun followDownloads() {
        var lastIdsVersion = -1L
        var knownActiveIds = emptyList<Long>()
        var widgetKey = ""
        var widgetAt = 0L
        var pausedSince = 0L
        while (true) {
            val active = withContext(Dispatchers.IO) {
                runCatching {
                    val version = repository.idsVersion()
                    val list = if (knownActiveIds.isNotEmpty() && version == lastIdsVersion && version != 0L) {
                        repository.queryIds(knownActiveIds)
                    } else {
                        val all = repository.items()
                        lastIdsVersion = repository.idsVersion()
                        all
                    }
                    list.filter { it.isActive }
                }.getOrDefault(emptyList())
            }
            if (active.isEmpty()) return
            knownActiveIds = active.map { it.id }
            val key = com.voluene.monobrowser.widget.DownloadRows.changeKey(active)
            val now = android.os.SystemClock.elapsedRealtime()
            if (key != widgetKey && now - widgetAt >= WIDGET_MS) {
                widgetKey = key
                widgetAt = now
                com.voluene.monobrowser.widget.WidgetUpdates.refresh(this, com.voluene.monobrowser.widget.WidgetKind.DOWNLOADS)
            }
            show(DownloadProgress.summary(active))
            val paused = active.all { it.status == DownloadStatus.PAUSED }
            if (!paused) pausedSince = 0L else if (pausedSince == 0L) pausedSince = now
            if (paused && now - pausedSince >= PAUSED_MAX_MS) return
            // Woken: a download may have come back that is not among the known ones (a failed one tried again).
            if (withTimeoutOrNull(if (paused) PAUSED_POLL_MS else POLL_MS) { wake.receive() } != null) knownActiveIds = emptyList()
        }
    }

    /** The day's time for `dataSync` services is used up: the system crashes the app unless the service ends at once. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        refused = true
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val act: ((Long) -> Unit)? = when (intent?.action) {
            ACTION_CANCEL -> repository::cancel
            ACTION_PAUSE -> repository::pause
            ACTION_RESUME -> repository::resume
            else -> null
        }
        if (act != null) {
            val ids = intent?.getLongArrayExtra(EXTRA_IDS) ?: longArrayOf()
            scope.launch(Dispatchers.IO) {
                ids.forEach { runCatching { act(it) } }
                wake.trySend(Unit)
            }
        } else {
            wake.trySend(Unit)
        }
        // Foreground right away (the first poll has not run yet).
        if (!foreground) show(DownloadProgress.Summary("", 0, 0, -1, emptyList()))
        return START_NOT_STICKY
    }

    private fun show(summary: DownloadProgress.Summary) {
        if (refused) return
        if (foreground && summary == lastSummary) return
        lastSummary = summary
        val title = when {
            summary.ids.size > 1 -> getString(R.string.downloads_count, summary.ids.size)
            summary.title.isNotBlank() -> summary.title
            else -> getString(R.string.menu_downloads)
        }
        val text = if (summary.total > 0) {
            getString(R.string.downloads_progress, Formatter.formatShortFileSize(this, summary.done), Formatter.formatShortFileSize(this, summary.total))
        } else {
            Formatter.formatShortFileSize(this, summary.done)
        }.let { if (summary.paused) getString(R.string.download_status_paused) + "  \u00b7  " + it else it }
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        if (Build.VERSION.SDK_INT >= 36) {
            builder.setStyle(Notification.ProgressStyle().setProgressIndeterminate(summary.percent < 0).setProgress(summary.percent.coerceAtLeast(0)))
            if (summary.percent >= 0) builder.setShortCriticalText("${summary.percent}%")
        } else {
            builder.setProgress(100, summary.percent.coerceAtLeast(0), summary.percent < 0)
            if (summary.percent >= 0) builder.setSubText("${summary.percent}%")
        }
        if (summary.ids.isNotEmpty()) {
            fun action(request: Int, label: Int, name: String, ids: List<Long>) {
                val intent = PendingIntent.getService(
                    this, request, Intent(this, DownloadProgressService::class.java).setAction(name).putExtra(EXTRA_IDS, ids.toLongArray()),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                builder.addAction(Notification.Action.Builder(null, getString(label), intent).build())
            }
            if (summary.pausable.isNotEmpty()) action(2, R.string.download_pause, ACTION_PAUSE, summary.pausable)
            else if (summary.resumable.isNotEmpty()) action(3, R.string.download_resume, ACTION_RESUME, summary.resumable)
            action(1, R.string.downloads_cancel, ACTION_CANCEL, summary.ids)
        }
        // Ask to be shown as a Live Update (status bar chip, Now Bar); the key NotificationCompat uses as well.
        builder.extras.putBoolean("android.requestPromotedOngoing", true)
        // One UI fills its Now Bar and Live Notification card from its own extras, not from the Android ones.
        if (SamsungLive.available) builder.extras.putAll(SamsungLive.progressExtras(this, title, text, summary.percent, R.drawable.ic_notification_download))
        val notification = builder.build()
        if (!foreground) {
            foreground = com.voluene.monobrowser.util.ForegroundStart.start(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            // Refused: stop now rather than run un-promoted until the system kills the process.
            if (!foreground) {
                refused = true
                stopSelf()
            }
        } else {
            runCatching { getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification) }
        }
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "downloads_live"
        private const val NOTIFICATION_ID = 43
        private const val POLL_MS = 1_000L
        /** The home screen widget is redrawn at most this often while downloading. */
        private const val WIDGET_MS = 2_000L
        private const val PAUSED_POLL_MS = 10_000L
        /** Waiting for a network does not use up the day's service time for ever. */
        private const val PAUSED_MAX_MS = 15 * 60_000L
        private const val ACTION_CANCEL = "com.voluene.monobrowser.download.CANCEL"
        private const val ACTION_PAUSE = "com.voluene.monobrowser.download.PAUSE"
        private const val ACTION_RESUME = "com.voluene.monobrowser.download.RESUME"
        private const val EXTRA_IDS = "ids"

        /** The service exists (main thread): an explicit Exit then keeps the process (see MonoApp.endAfterExit). */
        @Volatile var running = false
            private set

        /**
         * Our notification shows the progress (the system's only reports the result) when the app may post
         * notifications; otherwise the system's download notification, which needs no permission, shows it.
         */
        fun ownNotification(context: Context): Boolean =
            androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()

        /** [own]: the download is the app's own and needs the service to go on in the background, notification or not. */
        fun start(context: Context, own: Boolean = false) {
            if (!own && !ownNotification(context)) return
            val intent = Intent(context, DownloadProgressService::class.java)
            // A plain start while the app is in front (always, except for a download that ends up here from the background):
            // startForegroundService kills the app when a busy main thread, as right after a cold start, lets the service
            // answer seconds too late. The service puts itself in the foreground either way.
            if (runCatching { context.startService(intent) }.getOrNull() == null) {
                runCatching { androidx.core.content.ContextCompat.startForegroundService(context, intent) }
            }
        }
    }
}

/** Pure parts (unit-tested). */
object DownloadProgress {
    /** All running downloads in one line: first title, bytes, percent (-1 = unknown size). */
    data class Summary(
        val title: String, val done: Long, val total: Long, val percent: Int, val ids: List<Long>,
        /** Downloads a tap can pause; those it can go on with. */
        val pausable: List<Long> = emptyList(), val resumable: List<Long> = emptyList(),
        /** Nothing moves. */
        val paused: Boolean = false,
    )

    fun summary(items: List<DownloadItem>): Summary {
        val done = items.sumOf { it.downloadedBytes.coerceAtLeast(0) }
        val known = items.all { it.totalBytes > 0 }
        val total = if (known) items.sumOf { it.totalBytes } else 0L
        val percent = if (known && total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else -1
        return Summary(
            items.firstOrNull()?.title.orEmpty(), done, total, percent, items.map { it.id },
            pausable = items.filter { it.canPause }.map { it.id }, resumable = items.filter { it.canResume }.map { it.id },
            paused = items.isNotEmpty() && items.all { it.status == DownloadStatus.PAUSED },
        )
    }
}

/**
 * Samsung One UI Live Notifications (Now Bar, lock screen, status bar chip): One UI shows its own fields, not the
 * Android 16 Live Update ones; without them the Now Bar shows only the app name. Undocumented keys, as used by
 * other apps; ignored elsewhere. The manifest declares `com.samsung.android.support.ongoing_activity`.
 */
object SamsungLive {
    val available: Boolean get() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    private const val STYLE_PROGRESS = 2

    /** [percent] -1 = unknown size (no bar, the bytes only). */
    fun progressExtras(context: Context, title: String, text: String, percent: Int, icon: Int): android.os.Bundle =
        android.os.Bundle().apply {
            val chip = if (percent >= 0) "$percent%" else text
            val detail = if (percent >= 0) "$percent%  \u00b7  $text" else text
            putInt("android.ongoingActivityNoti.style", STYLE_PROGRESS)
            putString("android.ongoingActivityNoti.primaryInfo", title)
            putString("android.ongoingActivityNoti.secondaryInfo", detail)
            putString("android.ongoingActivityNoti.nowbarPrimaryInfo", title)
            putString("android.ongoingActivityNoti.nowbarSecondaryInfo", detail)
            putString("android.ongoingActivityNoti.chipExpandedText", chip)
            putParcelable("android.ongoingActivityNoti.chipIcon", android.graphics.drawable.Icon.createWithResource(context, icon))
            if (percent >= 0) {
                putInt("android.ongoingActivityNoti.progress", percent)
                putInt("android.ongoingActivityNoti.progressMax", 100)
            }
        }
}

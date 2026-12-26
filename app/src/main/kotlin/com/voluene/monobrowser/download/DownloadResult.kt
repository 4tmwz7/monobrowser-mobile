package com.voluene.monobrowser.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.voluene.monobrowser.MainActivity
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.IncomingIntent
import com.voluene.monobrowser.browser.InternalPage
import com.voluene.monobrowser.util.LocaleHelper
import com.voluene.monobrowser.widget.OpenDownloadActivity

/** The notification of an own download that has ended (the system's DownloadManager posts its own): a tap opens the file. */
object DownloadResult {
    private const val CHANNEL = "downloads_result"

    fun notify(context: Context, item: DownloadItem) {
        if (!DownloadProgressService.ownNotification(context)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val strings = LocaleHelper.localized(context)
        val done = item.status == DownloadStatus.DONE
        val id = (item.id % 100_000).toInt() // below zero: never one of the app's fixed ids
        val open = if (done) Intent(context, OpenDownloadActivity::class.java).putExtra(OpenDownloadActivity.EXTRA_ID, item.id)
        else Intent(context, MainActivity::class.java).setAction(IncomingIntent.ACTION_OPEN_SCREEN).putExtra(IncomingIntent.EXTRA_ID, InternalPage.DOWNLOADS.slug)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(item.title)
            .setContentText(strings.getString(if (done) R.string.download_status_done else R.string.download_failed))
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(context, id, open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
            .build()
        runCatching {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, strings.getString(R.string.downloads_channel_result), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
            )
            manager.notify(id, notification)
        }
    }
}

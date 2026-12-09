package com.voluene.monobrowser.update

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.voluene.monobrowser.BuildConfig
import com.voluene.monobrowser.MainActivity
import com.voluene.monobrowser.R
import com.voluene.monobrowser.util.LocaleHelper

/**
 * `MY_PACKAGE_REPLACED`: the app was just replaced by a new version. After an update started in the app a notification
 * "MonoBrowser updated to X" is posted (tap = open the app); an activity cannot be started from here (background
 * start limits, Android 10+). Posted only with the notification permission (Android 13+); not exported (only the system sends it).
 */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = UpdateNoticeStore.take(context)
        if (!UpdateNotice.shouldAnnounce(pending?.version, pending?.startedAtMs ?: 0L, System.currentTimeMillis(), BuildConfig.VERSION_NAME)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        post(LocaleHelper.localized(context.applicationContext), BuildConfig.VERSION_NAME)
    }

    private fun post(context: Context, version: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.update_notice_channel), NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(context.getString(R.string.update_notice_title, version))
            .setContentText(context.getString(R.string.update_notice_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    private companion object {
        const val CHANNEL = "updates"
        const val NOTIFICATION_ID = 0x5570
    }
}

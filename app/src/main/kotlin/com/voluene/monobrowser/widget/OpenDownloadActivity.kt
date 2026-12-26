package com.voluene.monobrowser.widget

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.voluene.monobrowser.MainActivity
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.IncomingIntent
import com.voluene.monobrowser.browser.InternalPage
import com.voluene.monobrowser.download.DownloadRepository
import com.voluene.monobrowser.download.DownloadStatus
import com.voluene.monobrowser.util.LocaleHelper

/**
 * A tap on a finished file in the downloads widget. A launcher would swallow a failed ACTION_VIEW silently, so the file is
 * opened from here; with no app for its type (or the file gone, or the read grant refused) the app's downloads screen
 * opens with a message instead. No UI of its own, not exported: only the widget's PendingIntents reach it, so no other
 * app can make this one hand out a read grant.
 */
class OpenDownloadActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getLongExtra(EXTRA_ID, -1L)
        val opened = runCatching {
            val downloads = DownloadRepository(this)
            val open = downloads.item(id)?.takeIf { it.status == DownloadStatus.DONE }?.let { downloads.viewIntent(id) }
            if (open != null) startActivity(open)
            open != null
        }.getOrDefault(false)
        if (!opened) {
            Toast.makeText(applicationContext, LocaleHelper.localized(applicationContext).getString(R.string.download_open_failed), Toast.LENGTH_SHORT).show()
            startActivity(
                Intent(this, MainActivity::class.java)
                    .setAction(IncomingIntent.ACTION_OPEN_SCREEN)
                    .putExtra(IncomingIntent.EXTRA_ID, InternalPage.DOWNLOADS.slug)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        finish() // before onResume, as Theme.NoDisplay requires
    }

    companion object {
        const val EXTRA_ID = "download_id"
    }
}

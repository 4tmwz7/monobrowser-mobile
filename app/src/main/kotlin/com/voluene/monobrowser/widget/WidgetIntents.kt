package com.voluene.monobrowser.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.voluene.monobrowser.MainActivity
import com.voluene.monobrowser.browser.IncomingIntent
import com.voluene.monobrowser.browser.InternalPage

/**
 * PendingIntents of the widgets. Opening the app goes to [MainActivity] as an explicit intent (parsed by [IncomingIntent],
 * the same path as the launcher shortcuts and the search widget); finished downloads and the read aloud buttons go to the
 * widgets' own components. Always [PendingIntent.FLAG_IMMUTABLE]. The request code
 * must differ per target: PendingIntents with equal action and data would share one (and its extras).
 */
internal object WidgetIntents {
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    fun request(kind: WidgetKind, slot: Int): Int = 1000 + kind.ordinal * 100 + slot

    private fun main(context: Context) = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun action(context: Context, request: Int, action: String, id: String? = null): PendingIntent {
        val intent = main(context).setAction(action)
        if (id != null) intent.putExtra(IncomingIntent.EXTRA_ID, id)
        return PendingIntent.getActivity(context, request, intent, FLAGS)
    }

    /** A link in a new tab (VIEW with the address, like a link from another app). */
    fun view(context: Context, request: Int, url: String): PendingIntent =
        PendingIntent.getActivity(context, request, main(context).setAction(Intent.ACTION_VIEW).setData(Uri.parse(url)), FLAGS)

    fun screen(context: Context, request: Int, page: InternalPage): PendingIntent =
        action(context, request, IncomingIntent.ACTION_OPEN_SCREEN, page.slug)

    /** Just brings the app to the front. */
    fun launch(context: Context, request: Int): PendingIntent = PendingIntent.getActivity(context, request, main(context), FLAGS)

    /** Opens a finished download through the (not exported) [OpenDownloadActivity], which has a fallback. */
    fun openDownload(context: Context, request: Int, id: Long): PendingIntent {
        val intent = Intent(context, OpenDownloadActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(OpenDownloadActivity.EXTRA_ID, id)
        return PendingIntent.getActivity(context, request, intent, FLAGS)
    }

    /** Read aloud buttons: a broadcast to the (not exported) [WidgetActionReceiver]. */
    fun control(context: Context, request: Int, action: String): PendingIntent =
        PendingIntent.getBroadcast(context, request, Intent(context, WidgetActionReceiver::class.java).setAction(action), FLAGS)
}

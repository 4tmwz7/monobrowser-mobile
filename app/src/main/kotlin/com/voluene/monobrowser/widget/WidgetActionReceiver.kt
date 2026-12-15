package com.voluene.monobrowser.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.voluene.monobrowser.MonoApp

/**
 * Read aloud buttons of the widget. Not exported: only the widget's own PendingIntents reach it. It acts only while the
 * player exists in this process (reading was started; the widget shows no buttons otherwise).
 */
class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val player = (context.applicationContext as? MonoApp)?.readAloudIfStarted ?: return
        when (intent.action) {
            TOGGLE -> if (player.state.value.speaking) player.pause() else player.resume()
            PREVIOUS -> player.skip(forward = false)
            NEXT -> player.skip(forward = true)
            STOP -> player.stop()
        }
    }

    companion object {
        const val TOGGLE = "com.voluene.monobrowser.widget.TOGGLE"
        const val PREVIOUS = "com.voluene.monobrowser.widget.PREVIOUS"
        const val NEXT = "com.voluene.monobrowser.widget.NEXT"
        const val STOP = "com.voluene.monobrowser.widget.STOP"
    }
}

package com.voluene.monobrowser.util

import android.app.Notification
import android.app.Service
import android.os.Build
import android.util.Log

/**
 * `startForeground` that never throws. Some OEM ROMs reject the typed call (or any call), and a swallowed failure
 * used to leave the service running un-promoted until the system killed the whole process 5-10 s later
 * ("did not then call Service.startForeground"). The typed call is tried first, then the plain one; the caller stops
 * the service when both fail.
 */
object ForegroundStart {
    fun start(service: Service, id: Int, notification: Notification, type: Int): Boolean {
        val typed = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) service.startForeground(id, notification, type)
            else service.startForeground(id, notification)
        }
        if (typed.isSuccess) return true
        Log.e("MonoForeground", "startForeground failed for ${service.javaClass.simpleName}", typed.exceptionOrNull())
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return runCatching { service.startForeground(id, notification) }
            .onFailure { Log.e("MonoForeground", "plain startForeground failed too", it) }
            .isSuccess
    }
}

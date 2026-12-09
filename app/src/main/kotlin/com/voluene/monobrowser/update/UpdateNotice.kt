package com.voluene.monobrowser.update

import android.content.Context

/**
 * "Updated to X, tap to open" after a self-update. Android kills the app when the new APK replaces it and does not start
 * it again, and since Android 10 a receiver may not start an activity from the background, so the way back is a
 * notification the user taps. Only an update the user started from inside the app announces itself: the install writes a
 * marker ([UpdateNoticeStore]) before the session is committed; an update from another source leaves no marker.
 */
object UpdateNotice {
    /** A marker older than this is stale (the install never finished, or a manual update much later). */
    const val MAX_AGE_MS = 6 * 60 * 60 * 1000L

    /**
     * Whether the freshly installed [installedVersion] should be announced: [pendingVersion] was recorded at
     * [startedAtMs] by our own install and the installed version has reached it. Pure.
     */
    fun shouldAnnounce(pendingVersion: String?, startedAtMs: Long, nowMs: Long, installedVersion: String): Boolean {
        if (pendingVersion.isNullOrBlank()) return false
        if (nowMs - startedAtMs !in 0..MAX_AGE_MS) return false
        val order = Versions.compare(installedVersion, pendingVersion) ?: return false
        return order >= 0
    }
}

/** The marker of an update started in the app (a tiny SharedPreferences file, written synchronously: the process is about to be killed). */
object UpdateNoticeStore {
    private const val FILE = "update_notice"
    private const val KEY_VERSION = "version"
    private const val KEY_AT = "at"

    class Pending(val version: String, val startedAtMs: Long)

    fun mark(context: Context, version: String, nowMs: Long = System.currentTimeMillis()) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_VERSION, version).putLong(KEY_AT, nowMs).commit()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    /** The marker, removed (it is announced at most once). */
    fun take(context: Context): Pending? {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val version = prefs.getString(KEY_VERSION, null)
        val at = prefs.getLong(KEY_AT, 0L)
        if (version != null) prefs.edit().clear().commit()
        return version?.let { Pending(it, at) }
    }
}

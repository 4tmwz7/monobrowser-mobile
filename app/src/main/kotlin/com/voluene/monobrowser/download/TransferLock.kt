package com.voluene.monobrowser.download

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager

/** Keeps the processor and Wi-Fi awake while something is being transferred. */
interface TransferLock {
    /** Taken, or kept for a while longer. */
    fun hold()
    fun release()

    object None : TransferLock {
        override fun hold() = Unit
        override fun release() = Unit
    }
}

/** A partial wake lock and a Wi-Fi lock: with the screen off a transfer would otherwise stall. */
class DeviceTransferLock(context: Context) : TransferLock {
    private val wake = runCatching {
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG).apply { setReferenceCounted(false) }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private val wifi = runCatching {
        (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, TAG).apply { setReferenceCounted(false) }
    }.getOrNull()

    override fun hold() {
        runCatching { wake?.acquire(TIMEOUT_MS) }
        runCatching { wifi?.acquire() }
    }

    override fun release() {
        runCatching { if (wake?.isHeld == true) wake.release() }
        runCatching { if (wifi?.isHeld == true) wifi.release() }
    }

    private companion object {
        const val TAG = "monobrowser:download"
        /** Renewed by the engine while bytes come in (see [DownloadEngine]). */
        const val TIMEOUT_MS = 10 * 60_000L
    }
}

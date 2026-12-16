package com.voluene.monobrowser.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File

/**
 * Startup-loop guard (pure). A launch that never reached its first frame counts as unfinished (a crash, an ANR kill,
 * the system killing the process while the first page loaded ...). After [SAFE_AFTER] unfinished launches in a row the
 * next one starts in safe mode: the saved tabs are kept but not restored (no WebView state, start page in front).
 */
object StartupGuard {
    const val SAFE_AFTER = 2

    /** The counter to write when a launch begins (before any risky work). */
    fun onLaunch(unfinished: Int): Int = (unfinished.coerceAtLeast(0) + 1).coerceAtMost(99)

    /** True when this launch should skip restoring the session (read the counter before [onLaunch]). */
    fun safeMode(unfinishedBefore: Int): Boolean = unfinishedBefore >= SAFE_AFTER

    /** The counter after the first frame: the launch finished. */
    const val FINISHED = 0

    fun parse(text: String?): Int = text?.trim()?.toIntOrNull()?.coerceIn(0, 99) ?: 0

    /**
     * The counter is reset a few seconds after the first frame, but a crash shortly after that (the first page's
     * renderer, a WebView native bug) is still a launch that never got going. Within [CRASH_WINDOW_MS] of the first
     * frame the uncaught-exception handler writes this launch's count back. Returns the value to write, or null.
     * [launchCount] = what this process wrote at launch (0 = no browser launch in this process); [firstFrameAtMs] = the
     * elapsed-realtime of the first frame (0 = not reached yet: the counter is still on disk, writing it again is harmless).
     */
    fun counterAfterCrash(launchCount: Int, firstFrameAtMs: Long, nowMs: Long): Int? = when {
        launchCount <= 0 -> null
        firstFrameAtMs <= 0L -> launchCount
        nowMs - firstFrameAtMs in 0..CRASH_WINDOW_MS -> launchCount
        else -> null
    }

    /** A crash this soon after the first frame still counts as an unfinished launch. */
    const val CRASH_WINDOW_MS = 15_000L
}

/** The text of a crash report (pure; the recorder fills in the device facts). */
object CrashReport {
    fun format(
        timeMs: Long,
        thread: String,
        appVersion: String,
        device: String,
        android: String,
        abis: String,
        webView: String,
        memory: String,
        stackTrace: String,
    ): String = buildString {
        appendLine("MonoBrowser crash report")
        appendLine("time: ${java.time.Instant.ofEpochMilli(timeMs)}")
        appendLine("app: $appVersion")
        appendLine("device: $device")
        appendLine("android: $android")
        appendLine("abi: $abis")
        appendLine("webview: $webView")
        appendLine("memory: $memory")
        appendLine("thread: $thread")
        appendLine()
        append(stackTrace.take(MAX_TRACE_CHARS))
    }

    /** Stack traces of deep Compose / WebView recursions can be huge; the report stays shareable as text. */
    const val MAX_TRACE_CHARS = 48_000
}

/**
 * Local crash diagnostics, no network: the last uncaught exception goes to `files/crash/last.txt` (the default handler
 * still runs, so the system behaves as before), and a small counter file implements [StartupGuard].
 * Everything here swallows its own errors: diagnostics must never become a crash of their own.
 */
object CrashRecorder {
    private const val TAG = "MonoCrash"
    private const val DIR = "crash"
    private const val LAST = "last.txt"
    private const val SEEN = "last.seen"
    private const val STARTUP = "startup.txt"

    @Volatile private var installed = false

    /** What [beginLaunch] wrote in this process (0 = no browser launch yet), see [StartupGuard.counterAfterCrash]. */
    @Volatile private var launchCount = 0

    /** `SystemClock.elapsedRealtime()` of this process's first frame (0 = not yet). */
    @Volatile private var firstFrameAt = 0L

    fun dir(context: Context) = File(context.filesDir, DIR)
    fun reportFile(context: Context) = File(dir(context), LAST)

    /** Chains a recorder in front of the current default handler (once per process). */
    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { record(app, thread, error) }
            if (previous != null) previous.uncaughtException(thread, error) else Runtime.getRuntime().halt(10)
        }
    }

    private fun record(context: Context, thread: Thread, error: Throwable) {
        val text = CrashReport.format(
            timeMs = System.currentTimeMillis(),
            thread = thread.name,
            appVersion = runCatching {
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                @Suppress("DEPRECATION")
                "${info.versionName} (${if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()}) ${context.packageName}"
            }.getOrDefault(context.packageName),
            device = "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})",
            android = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            abis = Build.SUPPORTED_ABIS.joinToString(),
            webView = webViewDescription(context),
            memory = memoryDescription(context),
            stackTrace = Log.getStackTraceString(error),
        )
        val dir = dir(context)
        dir.mkdirs()
        // Plain write (not atomic): the process is about to die, the fewer steps the better.
        File(dir, LAST).writeText(text)
        File(dir, SEEN).delete()
        // A crash right after the launch settled: it still counts as a launch that never got going.
        StartupGuard.counterAfterCrash(launchCount, firstFrameAt, android.os.SystemClock.elapsedRealtime())?.let {
            runCatching { writeTextAtomically(File(dir, STARTUP), it.toString()) }
        }
    }

    /** "package version", without touching the WebView provider itself (it may be what is broken). */
    fun webViewDescription(context: Context): String = runCatching {
        val pkg = android.webkit.WebView.getCurrentWebViewPackage()
        if (pkg == null) "unknown" else "${pkg.packageName} ${pkg.versionName}"
    }.getOrDefault("unavailable")

    private fun memoryDescription(context: Context): String = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val rt = Runtime.getRuntime()
        "avail ${info.availMem shr 20} MB / total ${info.totalMem shr 20} MB, lowRam=${am?.isLowRamDevice}, " +
            "class=${am?.memoryClass} MB, heap ${(rt.totalMemory() - rt.freeMemory()) shr 20}/${rt.maxMemory() shr 20} MB"
    }.getOrDefault("unknown")

    /** The last report, or null when there is none. */
    fun lastReport(context: Context): String? = runCatching { reportFile(context).takeIf { it.isFile }?.readText() }.getOrNull()

    /** True once per new report (the startup message is shown once; Settings → About keeps the report). */
    fun takeUnseen(context: Context): Boolean = runCatching {
        val dir = dir(context)
        if (!File(dir, LAST).isFile || File(dir, SEEN).exists()) return@runCatching false
        File(dir, SEEN).writeText("1")
        true
    }.getOrDefault(false)

    fun deleteReport(context: Context) {
        runCatching {
            File(dir(context), LAST).delete()
            File(dir(context), SEEN).delete()
        }
    }

    /**
     * A launch of the browser UI begins: returns true when it must start in safe mode ([StartupGuard]). Small
     * synchronous file IO on purpose: it has to be on disk before the risky part of the launch starts.
     */
    fun beginLaunch(context: Context): Boolean = runCatching {
        val file = File(dir(context), STARTUP)
        val before = StartupGuard.parse(runCatching { file.readText() }.getOrNull())
        val count = StartupGuard.onLaunch(before)
        // Atomic rename without fsync: preserves the counter across JVM/native crashes and ANR/LMK kills
        // (kernel page cache survives process death) without stalling frame 1 on eMMC/UFS storage.
        writeTextAtomically(file, count.toString(), sync = false) // a torn write would parse as 0 and reset the guard
        launchCount = count
        StartupGuard.safeMode(before)
    }.getOrDefault(false)

    /** The first frame of this process is on screen (starts the [StartupGuard.CRASH_WINDOW_MS] window). */
    fun firstFrame() {
        if (firstFrameAt == 0L) firstFrameAt = android.os.SystemClock.elapsedRealtime().coerceAtLeast(1L)
    }

    /** The launch settled a few seconds after its first frame: it counts as finished. */
    fun launchFinished(context: Context) {
        runCatching { writeTextAtomically(File(dir(context), STARTUP), StartupGuard.FINISHED.toString()) }
    }
}

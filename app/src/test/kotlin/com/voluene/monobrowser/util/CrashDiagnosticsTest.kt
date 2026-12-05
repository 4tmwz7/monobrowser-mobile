package com.voluene.monobrowser.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashDiagnosticsTest {
    @Test fun twoUnfinishedLaunchesInARowStartTheThirdInSafeMode() {
        var counter = StartupGuard.parse(null)
        assertFalse(StartupGuard.safeMode(counter)) // first launch ever
        counter = StartupGuard.onLaunch(counter) // ... and it crashes before the first frame
        assertFalse(StartupGuard.safeMode(counter))
        counter = StartupGuard.onLaunch(counter) // crashes again
        assertTrue(StartupGuard.safeMode(counter)) // third launch: safe mode
    }

    @Test fun aLaunchThatReachesItsFirstFrameResetsTheGuard() {
        var counter = StartupGuard.onLaunch(StartupGuard.onLaunch(0))
        counter = StartupGuard.FINISHED
        assertFalse(StartupGuard.safeMode(counter))
        assertEquals(1, StartupGuard.onLaunch(counter))
    }

    @Test fun crashSoonAfterTheFirstFrameStillCountsTheLaunch() {
        val window = StartupGuard.CRASH_WINDOW_MS
        // Before the first frame the counter is still this launch's: written again.
        assertEquals(2, StartupGuard.counterAfterCrash(launchCount = 2, firstFrameAtMs = 0, nowMs = 100))
        // 8 s after the first frame (the counter was reset at 5 s): counted again.
        assertEquals(1, StartupGuard.counterAfterCrash(launchCount = 1, firstFrameAtMs = 1_000, nowMs = 9_000))
        assertEquals(1, StartupGuard.counterAfterCrash(1, 1_000, 1_000 + window))
        // Later crashes are not startup problems.
        assertEquals(null, StartupGuard.counterAfterCrash(1, 1_000, 1_001 + window))
        // No browser launch in this process (a service woke it): nothing to count.
        assertEquals(null, StartupGuard.counterAfterCrash(0, 0, 100))
    }

    @Test fun twoLaunchesCrashingAfterTheFirstFrameStartTheThirdInSafeMode() {
        var disk = 0
        repeat(2) {
            val count = StartupGuard.onLaunch(disk)
            disk = StartupGuard.FINISHED // settled 5 s after the first frame ...
            disk = StartupGuard.counterAfterCrash(count, 1_000, 9_000) ?: disk // ... crash at 8 s
        }
        assertTrue(StartupGuard.safeMode(disk))
    }

    @Test fun garbageInTheCounterFileIsHarmless() {
        assertEquals(0, StartupGuard.parse("oops"))
        assertEquals(0, StartupGuard.parse(""))
        assertEquals(0, StartupGuard.parse("-5"))
        assertEquals(99, StartupGuard.parse("12345"))
        assertEquals(3, StartupGuard.parse(" 3\n"))
        assertEquals(99, StartupGuard.onLaunch(99))
    }

    @Test fun reportHasTheFactsAndATrimmedTrace() {
        val text = CrashReport.format(
            timeMs = 0, thread = "main", appVersion = "0.3.0 (300)", device = "Acme Phone", android = "8.0 (API 26)",
            abis = "armeabi-v7a", webView = "com.google.android.webview 120.0", memory = "avail 100 MB",
            stackTrace = "x".repeat(CrashReport.MAX_TRACE_CHARS + 500),
        )
        listOf("0.3.0 (300)", "Acme Phone", "API 26", "armeabi-v7a", "com.google.android.webview 120.0", "avail 100 MB", "thread: main")
            .forEach { assertTrue(it, text.contains(it)) }
        assertTrue(text.length < CrashReport.MAX_TRACE_CHARS + 1000)
    }
}

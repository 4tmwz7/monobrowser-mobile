package com.voluene.monobrowser.update

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class UpdateRunControllerTest {
    @Test fun cancelFollowedImmediatelyByStartKeepsFirstRunCancelledAndOrdersCleanup() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val controller = UpdateRunController(scope)
            val events = Collections.synchronizedList(mutableListOf<String>())
            val notice = AtomicReference<String?>(null)
            val run1Blocking = CountDownLatch(1)
            val unblockRun1 = CountDownLatch(1)
            val run2Done = CountDownLatch(1)
            val abortHookCalled = AtomicBoolean(false)

            val token1 = controller.start { token ->
                events.add("run1-start")
                token.attachAbort {
                    abortHookCalled.set(true)
                    unblockRun1.countDown()
                }
                run1Blocking.countDown()
                // Simulates a blocking socket read that ignores coroutine cancellation.
                unblockRun1.await(5, TimeUnit.SECONDS)
                token.clearAbort()
                if (token.cancelled) {
                    events.add("run1-aborted")
                    return@start
                }
                notice.set("v1-cancelled")
                events.add("run1-install")
            }

            assertTrue(run1Blocking.await(5, TimeUnit.SECONDS))

            // User taps Cancel, then immediately taps Update before run1 has finished exiting.
            controller.cancelAndCleanup {
                notice.set(null)
                events.add("cleanup")
            }
            val token2 = controller.start { token ->
                events.add("run2-start")
                if (!token.cancelled) {
                    notice.set("v2-fresh")
                    events.add("run2-install")
                }
                run2Done.countDown()
            }

            assertTrue(run2Done.await(5, TimeUnit.SECONDS))
            assertTrue(abortHookCalled.get())
            assertTrue(token1.cancelled)
            assertFalse(token2.cancelled)
            assertFalse(controller.isCurrent(token1))
            assertTrue(controller.isCurrent(token2))
            assertEquals("v2-fresh", notice.get())
            assertEquals(
                listOf("run1-start", "run1-aborted", "cleanup", "run2-start", "run2-install"),
                events,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test fun scheduledCleanupFinishesBeforeSubsequentStartMarksNotice() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val controller = UpdateRunController(scope)
            val notice = AtomicReference<String?>("old")
            val cleanupGate = CountDownLatch(1)
            val runDone = CountDownLatch(1)

            controller.scheduleCleanup {
                cleanupGate.await(5, TimeUnit.SECONDS)
                notice.set(null)
            }
            controller.start {
                notice.set("new")
                runDone.countDown()
            }

            cleanupGate.countDown()
            assertTrue(runDone.await(5, TimeUnit.SECONDS))
            assertEquals("new", notice.get())
        } finally {
            scope.cancel()
        }
    }
}

package com.voluene.monobrowser.ai

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiModelTrackerTest {
    @Test fun checkRemembersTheAvailability() = runTest {
        val model = FakeOnDeviceModel(ModelAvailability.DOWNLOADABLE)
        val tracker = AiModelTracker({ model }, this)
        assertNull(tracker.state.value.availability)
        assertEquals(ModelAvailability.DOWNLOADABLE, tracker.check(AiTask.SUMMARIZE, "pl"))
        assertEquals(ModelAvailability.DOWNLOADABLE, tracker.state.value.availability)
        assertEquals(listOf(AiTask.SUMMARIZE to "pl"), model.availabilityCalls)
    }

    @Test fun aModelThatThrowsIsUnavailable() = runTest {
        val model = FakeOnDeviceModel().apply { failAvailability = RuntimeException("boom") }
        val tracker = AiModelTracker({ model }, this)
        assertEquals(ModelAvailability.unavailable(UnavailableReason.ERROR), tracker.check())
    }

    @Test fun downloadReportsProgressAndEndsAvailable() = runTest {
        val model = FakeOnDeviceModel(ModelAvailability.DOWNLOADABLE).apply { downloadPauseMs = 100 }
        val tracker = AiModelTracker({ model }, this)
        tracker.startDownload()
        runCurrent()
        assertTrue(tracker.state.value.downloading)
        advanceTimeBy(250)
        assertEquals(100L, tracker.state.value.totalBytes)
        assertEquals(50L, tracker.state.value.downloadedBytes)
        assertEquals(0.5f, tracker.state.value.progress!!, 0.001f)
        advanceUntilIdle()
        val done = tracker.state.value
        assertFalse(done.downloading)
        assertNull(done.downloadFailure)
        assertEquals(ModelStatus.AVAILABLE, done.availability!!.status)
    }

    @Test fun aSecondStartWhileDownloadingDoesNothing() = runTest {
        val model = FakeOnDeviceModel(ModelAvailability.DOWNLOADABLE).apply { downloadPauseMs = 100 }
        val tracker = AiModelTracker({ model }, this)
        tracker.startDownload()
        runCurrent()
        tracker.startDownload()
        advanceUntilIdle()
        assertEquals(1, model.downloads)
    }

    @Test fun aFailedDownloadIsRememberedAndTheModelStaysDownloadable() = runTest {
        val model = FakeOnDeviceModel(ModelAvailability.DOWNLOADABLE).apply {
            downloadSteps = listOf(DownloadState.Started(10), DownloadState.Failed(AiFailure.NO_SPACE))
        }
        val tracker = AiModelTracker({ model }, this)
        tracker.startDownload()
        advanceUntilIdle()
        val state = tracker.state.value
        assertEquals(AiFailure.NO_SPACE, state.downloadFailure)
        assertFalse(state.downloading)
        assertEquals(ModelStatus.DOWNLOADABLE, state.availability!!.status)
        assertNull(AiModelTracker({ model }, this).state.value.progress)
    }

    @Test fun cancellingStopsTheDownload() = runTest {
        val model = FakeOnDeviceModel(ModelAvailability.DOWNLOADABLE).apply { downloadPauseMs = 100 }
        val tracker = AiModelTracker({ model }, this)
        tracker.startDownload()
        advanceTimeBy(150)
        tracker.cancelDownload()
        advanceUntilIdle()
        assertFalse(tracker.state.value.downloading)
        assertTrue(tracker.state.value.downloadedBytes < 100)
    }
}

package com.voluene.monobrowser.ai

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSessionTest {
    private val longText = "A sentence about gardens and their soil. ".repeat(400)
    private val page = PageText("Gardens", "https://x.org/g", longText, "pl")

    private class Rig(val model: FakeOnDeviceModel, val tracker: AiModelTracker, val session: AiSession, val extractions: IntArray)

    private fun TestScope.rig(
        model: FakeOnDeviceModel = FakeOnDeviceModel(),
        text: PageText? = page,
    ): Rig {
        val tracker = AiModelTracker({ model }, this)
        val extractions = intArrayOf(0)
        val session = AiSession(model, tracker, this, "pl") { extractions[0]++; text }
        return Rig(model, tracker, session, extractions)
    }

    @Test fun summaryStreamsAndEnds() = runTest {
        val r = rig()
        r.model.scripts += FakeOnDeviceModel.Script.Pieces(listOf("- one\n", "- two"), pauseMs = 10)
        r.session.start()
        runCurrent()
        assertEquals(AiPhase.GENERATING, r.session.state.value.phase)
        advanceTimeBy(15)
        assertEquals("- one\n", r.session.state.value.answer)
        advanceUntilIdle()
        val state = r.session.state.value
        assertEquals(AiPhase.DONE, state.phase)
        assertEquals("- one\n- two", state.answer)
        assertEquals("- one\n- two", state.answerText)
        assertEquals(1, r.extractions[0])
        val request = r.model.requests.single()
        assertEquals(AiTask.SUMMARIZE, request.task)
        assertEquals("pl", request.language)
        assertTrue(request.prompt.contains("in Polish"))
        assertEquals(request.source, request.prompt.substringAfter("<page>\n").substringBefore("\n</page>"))
    }

    @Test fun aLongPageIsCutToTheContextAndTheSheetSaysSo() = runTest {
        val r = rig()
        r.session.start()
        advanceUntilIdle()
        assertTrue(r.session.state.value.truncated)
        assertTrue(r.model.requests.single().source!!.length < longText.length)
        val short = rig(text = page.copy(text = "A short page."))
        short.session.start()
        advanceUntilIdle()
        assertFalse(short.session.state.value.truncated)
    }

    @Test fun unavailableModelIsReportedWithItsReasonAndNothingElseRuns() = runTest {
        val r = rig(FakeOnDeviceModel(ModelAvailability.unavailable(UnavailableReason.UNSUPPORTED)))
        r.session.start()
        advanceUntilIdle()
        assertEquals(AiPhase.UNAVAILABLE, r.session.state.value.phase)
        assertEquals(UnavailableReason.UNSUPPORTED, r.session.state.value.unavailable)
        assertEquals(0, r.extractions[0])
        assertTrue(r.model.requests.isEmpty())
    }

    @Test fun aModelThatThrowsWhenAskedIsUnavailableNotACrash() = runTest {
        val model = FakeOnDeviceModel().apply { failAvailability = IllegalStateException("no aicore") }
        val r = rig(model)
        r.session.start()
        advanceUntilIdle()
        assertEquals(AiPhase.UNAVAILABLE, r.session.state.value.phase)
        assertEquals(UnavailableReason.ERROR, r.session.state.value.unavailable)
    }

    @Test fun downloadableModelWaitsForTheUserThenDownloadsAndGoesOn() = runTest {
        val model = FakeOnDeviceModel(ModelAvailability.DOWNLOADABLE).apply { downloadPauseMs = 100 }
        val r = rig(model)
        r.session.start()
        runCurrent()
        assertEquals(AiPhase.NEEDS_DOWNLOAD, r.session.state.value.phase)
        assertEquals(0, model.downloads)
        r.session.download()
        advanceTimeBy(250)
        val mid = r.session.state.value
        assertEquals(AiPhase.DOWNLOADING, mid.phase)
        assertEquals(100L, mid.totalBytes)
        assertTrue(mid.progress!! in 0f..1f)
        advanceUntilIdle()
        assertEquals(1, model.downloads)
        assertEquals(AiPhase.DONE, r.session.state.value.phase)
        assertTrue(r.session.state.value.answerText.startsWith("echo:"))
    }

    @Test fun aFailedDownloadIsAFailureTheUserCanRetry() = runTest {
        val model = FakeOnDeviceModel(ModelAvailability.DOWNLOADABLE).apply {
            downloadSteps = listOf(DownloadState.Started(10), DownloadState.Failed(AiFailure.NO_SPACE))
        }
        val r = rig(model)
        r.session.start()
        runCurrent()
        r.session.download()
        advanceUntilIdle()
        assertEquals(AiPhase.FAILED, r.session.state.value.phase)
        assertEquals(AiFailure.NO_SPACE, r.session.state.value.failure)
    }

    @Test fun aDownloadRunningElsewhereIsWaitedFor() = runTest {
        val model = FakeOnDeviceModel(ModelAvailability.DOWNLOADING)
        val r = rig(model)
        r.session.start()
        advanceTimeBy(2500)
        assertEquals(AiPhase.DOWNLOADING, r.session.state.value.phase)
        model.availability = ModelAvailability.AVAILABLE
        advanceUntilIdle()
        assertEquals(AiPhase.DONE, r.session.state.value.phase)
    }

    @Test fun aPageWithoutTextIsNotSentToTheModel() = runTest {
        val r = rig(text = null)
        r.session.start()
        advanceUntilIdle()
        assertEquals(AiPhase.NO_TEXT, r.session.state.value.phase)
        assertTrue(r.model.requests.isEmpty())
        val blank = rig(text = page.copy(text = "  "))
        blank.session.start()
        advanceUntilIdle()
        assertEquals(AiPhase.NO_TEXT, blank.session.state.value.phase)
    }

    @Test fun inputTooLargeIsRetriedWithLessText() = runTest {
        val r = rig()
        r.model.scripts += FakeOnDeviceModel.Script.Fail(AiFailure.TOO_LARGE)
        r.model.scripts += FakeOnDeviceModel.Script.Pieces(listOf("ok"))
        r.session.start()
        advanceUntilIdle()
        assertEquals(AiPhase.DONE, r.session.state.value.phase)
        assertEquals("ok", r.session.state.value.answerText)
        val (first, second) = r.model.requests
        assertTrue(second.source!!.length < first.source!!.length * 0.7)
    }

    @Test fun inputThatNeverFitsEndsAsAFailure() = runTest {
        val r = rig()
        repeat(10) { r.model.scripts += FakeOnDeviceModel.Script.Fail(AiFailure.TOO_LARGE) }
        r.session.start()
        advanceUntilIdle()
        assertEquals(AiPhase.FAILED, r.session.state.value.phase)
        assertEquals(AiFailure.TOO_LARGE, r.session.state.value.failure)
        assertEquals(4, r.model.requests.size)
    }

    @Test fun busyModelIsRetriedAfterItsDelayAndGivenUpOnEventually() = runTest {
        val r = rig()
        r.model.scripts += FakeOnDeviceModel.Script.Fail(AiFailure.BUSY, retryAfterMs = 3000)
        r.model.scripts += FakeOnDeviceModel.Script.Pieces(listOf("done"))
        r.session.start()
        advanceTimeBy(2000)
        assertEquals(1, r.model.requests.size)
        advanceUntilIdle()
        assertEquals(2, r.model.requests.size)
        assertEquals("done", r.session.state.value.answerText)

        val stuck = rig()
        repeat(10) { stuck.model.scripts += FakeOnDeviceModel.Script.Fail(AiFailure.BUSY) }
        stuck.session.start()
        advanceUntilIdle()
        assertEquals(AiFailure.BUSY, stuck.session.state.value.failure)
        assertEquals(4, stuck.model.requests.size)
    }

    @Test fun otherFailuresKeepWhatWasWritten() = runTest {
        val r = rig()
        r.model.scripts += FakeOnDeviceModel.Script.Fail(AiFailure.QUOTA, pieces = listOf("partial"))
        r.session.start()
        advanceUntilIdle()
        val state = r.session.state.value
        assertEquals(AiPhase.FAILED, state.phase)
        assertEquals(AiFailure.QUOTA, state.failure)
        assertEquals("partial", state.answerText)
        assertEquals(1, r.model.requests.size)
    }

    @Test fun anEmptyAnswerIsAFailure() = runTest {
        val r = rig()
        r.model.scripts += FakeOnDeviceModel.Script.Pieces(emptyList())
        r.session.start()
        advanceUntilIdle()
        assertEquals(AiFailure.EMPTY, r.session.state.value.failure)
    }

    @Test fun retryStartsTheSummaryOver() = runTest {
        val r = rig()
        r.model.scripts += FakeOnDeviceModel.Script.Fail(AiFailure.UNKNOWN)
        r.model.scripts += FakeOnDeviceModel.Script.Pieces(listOf("second try"))
        r.session.start()
        advanceUntilIdle()
        assertEquals(AiPhase.FAILED, r.session.state.value.phase)
        r.session.retry()
        advanceUntilIdle()
        assertEquals(AiPhase.DONE, r.session.state.value.phase)
        assertEquals("second try", r.session.state.value.answerText)
        assertEquals(1, r.extractions[0])
    }

    @Test fun stoppingKeepsTheTextWrittenSoFar() = runTest {
        val r = rig()
        r.model.scripts += FakeOnDeviceModel.Script.Pieces(listOf("a", "b", "c"), pauseMs = 100)
        r.session.start()
        advanceTimeBy(150)
        r.session.stop()
        advanceUntilIdle()
        val state = r.session.state.value
        assertEquals(AiPhase.DONE, state.phase)
        assertEquals("a", state.answerText)
        // Stopped before anything was written: nothing to show, but a way to try again.
        val early = rig()
        early.model.scripts += FakeOnDeviceModel.Script.Pieces(listOf("x"), pauseMs = 100)
        early.session.start()
        advanceTimeBy(50)
        early.session.stop()
        advanceUntilIdle()
        assertEquals(AiPhase.FAILED, early.session.state.value.phase)
        assertEquals(AiFailure.CANCELLED, early.session.state.value.failure)
        assertEquals("", early.session.state.value.answer)
    }

    @Test fun closingStopsEverythingAndLaterCallsDoNothing() = runTest {
        val r = rig()
        r.model.scripts += FakeOnDeviceModel.Script.Pieces(listOf("a", "b"), pauseMs = 100)
        r.session.start()
        advanceTimeBy(150)
        r.session.close()
        advanceUntilIdle()
        assertEquals("a", r.session.state.value.answerText)
        r.session.retry()
        advanceUntilIdle()
        assertEquals(1, r.model.requests.size)
        assertNull(r.session.state.value.failure)
    }
}

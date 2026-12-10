package com.voluene.monobrowser.ai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FakeOnDeviceModelTest {
    @Test fun streamsThePiecesOfTheScriptAndRecordsTheRequest() = runTest {
        val model = FakeOnDeviceModel()
        model.scripts += FakeOnDeviceModel.Script.Pieces(listOf("Hel", "lo"))
        val request = GenerationRequest(AiTask.SUMMARIZE, "hi")
        assertEquals(listOf("Hel", "lo"), model.generate(request).toList())
        assertEquals("Hello", FakeOnDeviceModel().apply { scripts += FakeOnDeviceModel.Script.Pieces(listOf("Hel", "lo")) }.generateText(request))
        assertEquals(listOf(request), model.requests)
    }

    @Test fun echoesWhenNothingIsScripted() = runTest {
        assertEquals("echo: last line", FakeOnDeviceModel().generateText(GenerationRequest(AiTask.SUMMARIZE, "first\nlast line")))
    }

    @Test fun failsAfterTheScriptedPiecesWithTheFailure() = runTest {
        val model = FakeOnDeviceModel()
        model.scripts += FakeOnDeviceModel.Script.Fail(AiFailure.BUSY, listOf("a"), retryAfterMs = 5)
        val got = StringBuilder()
        try {
            model.generate(GenerationRequest(AiTask.SUMMARIZE, "x")).collect { got.append(it) }
            fail("expected a failure")
        } catch (e: OnDeviceModelException) {
            assertEquals(AiFailure.BUSY, e.failure)
            assertEquals(5L, e.retryAfterMs)
        }
        assertEquals("a", got.toString())
    }

    @Test fun downloadPlaysItsStepsAndMakesTheModelAvailable() = runTest {
        val model = FakeOnDeviceModel(ModelAvailability.DOWNLOADABLE)
        val steps = model.download().toList()
        assertEquals(DownloadState.Started(100), steps.first())
        assertEquals(DownloadState.Completed, steps.last())
        assertEquals(ModelStatus.AVAILABLE, model.availability().status)
        assertEquals(1, model.downloads)
    }

    @Test fun aFailedDownloadStaysDownloadable() = runTest {
        val model = FakeOnDeviceModel(ModelAvailability.DOWNLOADABLE)
        model.downloadSteps = listOf(DownloadState.Started(10), DownloadState.Failed(AiFailure.NO_SPACE))
        assertTrue(model.download().toList().last() is DownloadState.Failed)
        assertEquals(ModelStatus.DOWNLOADABLE, model.availability().status)
        assertFalse(model.closed)
        model.close()
        assertTrue(model.closed)
    }
}

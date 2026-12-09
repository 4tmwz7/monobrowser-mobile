package com.voluene.monobrowser.ai.agent

import com.voluene.monobrowser.ai.AiFailure
import com.voluene.monobrowser.ai.AiModelTracker
import com.voluene.monobrowser.ai.AiTask
import com.voluene.monobrowser.ai.FakeOnDeviceModel
import com.voluene.monobrowser.ai.FakeOnDeviceModel.Script
import com.voluene.monobrowser.ai.ModelAvailability
import com.voluene.monobrowser.ai.UnavailableReason
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSessionTest {
    private class Rig(val model: FakeOnDeviceModel, val env: FakeAgentEnv, val session: AgentSession)

    private fun TestScope.rig(
        model: FakeOnDeviceModel = FakeOnDeviceModel(),
        isPrivate: Boolean = false,
        limits: AgentLimits = AgentLimits(),
    ): Rig {
        val env = FakeAgentEnv(tabs = listOf(tab(1, "A", active = true), tab(2, "B")), pages = mutableMapOf(1L to page(1, "A", "Page A text.")))
        val tracker = AiModelTracker({ model }, this)
        return Rig(model, env, AgentSession(model, tracker, this, env, "pl", isPrivate, limits))
    }

    @Test fun checksTheModelThenWaitsForATask() = runTest {
        val r = rig()
        assertEquals(AgentPhase.CHECKING, r.session.state.value.phase)
        r.session.start()
        advanceUntilIdle()
        assertEquals(AgentPhase.READY, r.session.state.value.phase)
        assertEquals(listOf(AiTask.GENERIC to "pl"), r.model.availabilityCalls)
    }

    @Test fun unavailableModelIsReportedAndNoTaskRuns() = runTest {
        val r = rig(FakeOnDeviceModel(ModelAvailability.unavailable(UnavailableReason.UNSUPPORTED)))
        r.session.start()
        advanceUntilIdle()
        assertEquals(AgentPhase.UNAVAILABLE, r.session.state.value.phase)
        assertEquals(UnavailableReason.UNSUPPORTED, r.session.state.value.unavailable)
        r.session.run("do something")
        advanceUntilIdle()
        assertEquals(AgentPhase.UNAVAILABLE, r.session.state.value.phase)
        assertTrue(r.model.requests.isEmpty())
    }

    @Test fun downloadsTheModelWhenNeeded() = runTest {
        val r = rig(FakeOnDeviceModel(ModelAvailability.DOWNLOADABLE))
        r.session.start()
        advanceUntilIdle()
        assertEquals(AgentPhase.NEEDS_DOWNLOAD, r.session.state.value.phase)
        r.session.download()
        advanceUntilIdle()
        assertEquals(1, r.model.downloads)
        assertEquals(AgentPhase.READY, r.session.state.value.phase)
    }

    @Test fun runsATaskAndShowsTheStepsAndTheAnswer() = runTest {
        val r = rig()
        r.model.scripts += Script.Pieces(listOf("""{"tool":"read_tab","id":1}"""))
        r.model.scripts += Script.Pieces(listOf("""{"tool":"answer","text":"Page A has text."}"""))
        r.session.start()
        advanceUntilIdle()
        r.session.run("  what is on   page A? ")
        runCurrent()
        advanceUntilIdle()
        val s = r.session.state.value
        assertEquals(AgentPhase.DONE, s.phase)
        assertEquals("what is on page A?", s.task)
        assertEquals("Page A has text.", s.answer!!.text)
        assertEquals(listOf("read_tab"), s.steps.map { it.tool })
    }

    @Test fun aQuestionToTheUserPausesTheRunUntilTheyAnswer() = runTest {
        val r = rig()
        r.model.scripts += Script.Pieces(listOf("""{"tool":"close_tabs","ids":[2]}"""))
        r.model.scripts += Script.Pieces(listOf("""{"tool":"answer","text":"closed B"}"""))
        r.session.start()
        advanceUntilIdle()
        r.session.run("close tab B")
        runCurrent() // not advanceUntilIdle: that would run the clock out on the user's answer
        val waiting = r.session.state.value
        assertEquals(AgentPhase.CONFIRMING, waiting.phase)
        assertEquals(listOf(2L), (waiting.pending as ConfirmRequest.Close).tabs.map { it.id })
        assertTrue(r.env.closed.isEmpty())
        r.session.confirm(true)
        advanceUntilIdle()
        assertEquals(AgentPhase.DONE, r.session.state.value.phase)
        assertNull(r.session.state.value.pending)
        assertEquals(listOf(2L), r.env.closed)
    }

    @Test fun decliningKeepsTheTabs() = runTest {
        val r = rig()
        r.model.scripts += Script.Pieces(listOf("""{"tool":"close_tabs","ids":[2]}"""))
        r.model.scripts += Script.Pieces(listOf("""{"tool":"answer","text":"ok"}"""))
        r.session.start()
        advanceUntilIdle()
        r.session.run("close tab B")
        runCurrent()
        r.session.confirm(false)
        advanceUntilIdle()
        assertTrue(r.env.closed.isEmpty())
        assertEquals(StepStatus.DECLINED, r.session.state.value.steps.single().status)
    }

    @Test fun cancelStopsEverythingEvenWhileAQuestionIsOpen() = runTest {
        val r = rig()
        r.model.scripts += Script.Pieces(listOf("""{"tool":"close_tabs","ids":[2]}"""))
        r.model.scripts += Script.Pieces(listOf("""{"tool":"answer","text":"ok"}"""))
        r.session.start()
        advanceUntilIdle()
        r.session.run("close tab B")
        runCurrent()
        assertEquals(AgentPhase.CONFIRMING, r.session.state.value.phase)
        r.session.cancel()
        advanceUntilIdle()
        assertEquals(AgentPhase.CANCELLED, r.session.state.value.phase)
        assertNull(r.session.state.value.pending)
        assertTrue(r.env.closed.isEmpty())
        assertEquals(1, r.model.requests.size)
        // A new task can follow.
        r.model.scripts += Script.Pieces(listOf("""{"tool":"answer","text":"again"}"""))
        r.session.run("again")
        advanceUntilIdle()
        assertEquals(AgentPhase.DONE, r.session.state.value.phase)
    }

    @Test fun cancelWhileTheModelWorks() = runTest {
        val r = rig()
        r.model.scripts += Script.Pieces(listOf("""{"tool":"list_tabs"}"""), pauseMs = 10_000)
        r.session.start()
        advanceUntilIdle()
        r.session.run("list")
        runCurrent()
        assertEquals(AgentPhase.RUNNING, r.session.state.value.phase)
        r.session.cancel()
        advanceUntilIdle()
        assertEquals(AgentPhase.CANCELLED, r.session.state.value.phase)
    }

    @Test fun failuresAreShown() = runTest {
        val r = rig()
        r.model.scripts += Script.Fail(AiFailure.BACKGROUND)
        r.session.start()
        advanceUntilIdle()
        r.session.run("x")
        advanceUntilIdle()
        val s = r.session.state.value
        assertEquals(AgentPhase.FAILED, s.phase)
        assertEquals(AgentFailure.MODEL, s.failure)
        assertEquals(AiFailure.BACKGROUND, s.aiFailure)
    }

    @Test fun tasksAreIgnoredWhileOneRunsAndWhenBlank() = runTest {
        val r = rig()
        r.model.scripts += Script.Pieces(listOf("""{"tool":"answer","text":"one"}"""), pauseMs = 100)
        r.session.start()
        advanceUntilIdle()
        r.session.run("   ")
        assertEquals(AgentPhase.READY, r.session.state.value.phase)
        r.session.run("first")
        r.session.run("second")
        advanceUntilIdle()
        assertEquals("first", r.session.state.value.task)
        assertEquals(1, r.model.requests.size)
    }

    @Test fun closedSessionDoesNothing() = runTest {
        val r = rig()
        r.session.close()
        r.session.start()
        advanceUntilIdle()
        assertEquals(AgentPhase.CHECKING, r.session.state.value.phase)
        assertFalse(r.session.isPrivate)
        assertTrue(r.model.availabilityCalls.isEmpty())
    }

    @Test fun privateFlagIsKept() = runTest {
        assertTrue(rig(isPrivate = true).session.isPrivate)
    }
}

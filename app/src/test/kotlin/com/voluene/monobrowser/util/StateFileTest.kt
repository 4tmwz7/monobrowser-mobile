package com.voluene.monobrowser.util

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class StateFileTest {
    private fun file(text: String?) = File.createTempFile("state", ".txt").apply { deleteOnExit(); if (text == null) delete() else writeText(text) }

    private fun state(f: File, scope: TestScope, background: Boolean) =
        StateFile(f, "initial", { it.takeIf { t -> t.isNotBlank() } }, { it }, scope, StandardTestDispatcher(scope.testScheduler), background)

    @Test fun eagerLoadReadsAtConstruction() {
        val scope = TestScope()
        val s = state(file("saved"), scope, background = false)
        assertEquals("saved", s.state.value)
        assertTrue(s.existed)
    }

    @Test fun backgroundLoadPublishesLater() {
        val scope = TestScope()
        val s = state(file("saved"), scope, background = true)
        assertEquals("initial", s.state.value)
        scope.advanceUntilIdle()
        assertEquals("saved", s.state.value)
        assertFalse(s.existed)
    }

    @Test fun valueAndUpdateNeverSeeTheUnloadedDefault() {
        val scope = TestScope()
        val s = state(file("saved"), scope, background = true)
        assertEquals("saved", s.value) // read on demand
        val t = state(file("saved"), scope, background = true)
        t.update { "$it+1" } // applied to the file's value, not to "initial"
        scope.advanceUntilIdle()
        assertEquals("saved+1", t.state.value)
    }

    @Test fun missingFileKeepsInitial() {
        val scope = TestScope()
        val s = state(file(null), scope, background = true)
        scope.advanceUntilIdle()
        assertEquals("initial", s.value)
    }

    @Test fun unchangedUpdateDoesNotRewriteFile() {
        val scope = TestScope()
        var encodes = 0
        val f = file("same")
        val s = StateFile(
            file = f,
            initial = "initial",
            decode = { it.takeIf { t -> t.isNotBlank() } },
            encode = { encodes++; it },
            scope = scope,
            dispatcher = StandardTestDispatcher(scope.testScheduler),
            loadInBackground = false,
        )
        s.update { it }
        scope.advanceUntilIdle()
        assertEquals(0, encodes)
        s.update { "changed" }
        scope.advanceUntilIdle()
        assertEquals(1, encodes)
        assertEquals("changed", f.readText())
    }

    @Test fun preloadedValueSkipsDiskRead() {
        val scope = TestScope()
        var decodes = 0
        val f = file("on-disk")
        val s = StateFile(
            file = f,
            initial = "initial",
            decode = { decodes++; it },
            encode = { it },
            scope = scope,
            dispatcher = StandardTestDispatcher(scope.testScheduler),
            loadInBackground = false,
            preloaded = "preloaded" to true,
        )
        assertEquals("preloaded", s.value)
        assertTrue(s.existed)
        assertEquals(0, decodes)
    }

    private fun digits(f: File, scope: TestScope, preloaded: Pair<String, Boolean>? = null) = StateFile(
        f, "0", { it.takeIf { t -> t.all(Char::isDigit) } }, { it }, scope, StandardTestDispatcher(scope.testScheduler), preloaded = preloaded,
    )

    @Test fun anUnreadableFileIsKeptAsideAndReportedLost() {
        val scope = TestScope()
        val f = file("damaged!")
        val aside = File(f.path + ".damaged").apply { deleteOnExit() }
        val s = digits(f, scope)
        assertTrue(s.damagedNow)
        assertTrue(s.lost)
        assertEquals("damaged!", f.readText()) // untouched until something is written
        s.update { "5" }
        scope.advanceUntilIdle()
        assertEquals("5", f.readText())
        assertEquals("damaged!", aside.readText())

        // Also known in the next launch, until a sync brought the data back.
        val next = digits(f, scope)
        assertFalse(next.damagedNow)
        assertTrue(next.lost)
        next.lossHandled()
        assertFalse(next.lost)
        assertEquals("damaged!", File(f.path + ".damaged.old").apply { deleteOnExit() }.readText())
    }

    @Test fun aFailedPreloadStillFindsTheDamage() {
        val scope = TestScope()
        assertTrue(digits(file("damaged!"), scope, preloaded = "0" to false).damagedNow)
        assertFalse(digits(file(null), scope, preloaded = "0" to false).damagedNow)
    }

    @Test fun writesOutliveTheOwnersScope() {
        val scope = TestScope()
        val owner = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Job())
        val f = file("1")
        val s = StateFile(f, "0", { it }, { it }, owner, writeScope = scope)
        s.update { "2" }
        owner.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
        scope.advanceUntilIdle()
        assertEquals("2", f.readText())
    }

    @Test fun flushWritesSynchronouslyBeforeScopeRuns() {
        val scope = TestScope()
        val f = file("1")
        val s = state(f, scope, background = false)
        s.update { "2" }
        assertEquals("1", f.readText()) // queued, not yet written
        s.flush()
        assertEquals("2", f.readText())
    }

    @Test fun lossHandledClearsUnreadableBeforeAnyWrite() {
        val scope = TestScope()
        val f = file("damaged!")
        val old = File(f.path + ".damaged.old").apply { deleteOnExit() }
        val s = digits(f, scope)
        assertTrue(s.lost)
        s.lossHandled()
        assertFalse(s.lost)
        assertEquals("damaged!", old.readText())
    }
}

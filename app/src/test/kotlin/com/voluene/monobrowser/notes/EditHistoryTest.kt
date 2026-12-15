package com.voluene.monobrowser.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditHistoryTest {
    private var now = 0L
    private fun history(initial: String = "") = EditHistory(TextState(initial, 0), clock = { now })
    private fun t(text: String) = TextState(text, text.length)

    @Test fun undoAndRedoWalkThroughSteps() {
        val h = history()
        h.record(t("a"), typing = false)
        h.record(t("ab"), typing = false)
        assertEquals("a", h.undo()!!.text)
        assertEquals("", h.undo()!!.text)
        assertNull(h.undo())
        assertEquals("a", h.redo()!!.text)
        assertEquals("ab", h.redo()!!.text)
        assertNull(h.redo())
    }

    @Test fun quickKeystrokesAreOneStep() {
        val h = history()
        for (word in listOf("h", "he", "hel", "hell", "hello")) { h.record(t(word), typing = true); now += 100 }
        assertEquals("", h.undo()!!.text)
        assertFalse(h.canUndo)
    }

    @Test fun aPauseStartsANewStep() {
        val h = history()
        h.record(t("a"), typing = true)
        now += 2_000
        h.record(t("ab"), typing = true)
        assertEquals("a", h.undo()!!.text)
    }

    @Test fun aSpaceClosesTheGroupSoUndoGoesWordByWord() {
        val h = history()
        for (text in listOf("hi", "hi ", "hi t", "hi to")) { h.record(t(text), typing = true); now += 50 }
        assertEquals("hi ", h.undo()!!.text)
        assertEquals("", h.undo()!!.text)
    }

    @Test fun nonTypingEditsAreSeparateSteps() {
        val h = history()
        h.record(t("a"), typing = true)
        h.record(t("**a**"), typing = false)
        h.record(t("**a**b"), typing = true)
        assertEquals("**a**", h.undo()!!.text)
        assertEquals("a", h.undo()!!.text)
    }

    @Test fun anEditAfterUndoDropsTheRedoBranch() {
        val h = history()
        h.record(t("a"), typing = false)
        h.record(t("ab"), typing = false)
        h.undo()
        h.record(t("ax"), typing = false)
        assertFalse(h.canRedo)
        assertEquals("a", h.undo()!!.text)
    }

    @Test fun selectionOnlyChangesAreNotSteps() {
        val h = history("abc")
        h.record(TextState("abc", 1), typing = false)
        assertFalse(h.canUndo)
    }

    @Test fun oldStepsAreDroppedBeyondTheLimits() {
        val h = EditHistory(TextState("", 0), clock = { now }, maxEntries = 5)
        repeat(20) { h.record(t("x".repeat(it + 1)), typing = false) }
        var steps = 0
        while (h.undo() != null) steps++
        assertTrue(steps <= 4)
        val big = EditHistory(TextState("", 0), clock = { now }, maxChars = 100)
        repeat(10) { big.record(t("y".repeat(60 + it)), typing = false) }
        var bigSteps = 0
        while (big.undo() != null) bigSteps++
        assertTrue(bigSteps <= 2)
    }

    @Test fun keystrokeDetection() {
        assertTrue(EditHistory.isKeystroke("ab", "abc"))
        assertTrue(EditHistory.isKeystroke("abc", "ac"))
        assertFalse(EditHistory.isKeystroke("ab", "abcd"))
        assertFalse(EditHistory.isKeystroke("abc", "xyz"))
        assertFalse(EditHistory.isKeystroke("ab", "ab"))
    }
}

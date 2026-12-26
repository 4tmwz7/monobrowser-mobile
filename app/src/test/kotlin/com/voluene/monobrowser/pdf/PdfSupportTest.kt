package com.voluene.monobrowser.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfSupportTest {
    private val closed = ArrayList<String>()
    private fun thing(name: String) = AutoCloseable { closed += name }

    @Test fun eachClientKeepsOneDocument() {
        val documents = PerClient<String, AutoCloseable>()
        documents.put("a", thing("a1"))
        documents.put("b", thing("b1"))
        documents.put("a", thing("a2"))
        assertEquals(listOf("a1"), closed)
        documents.close("a")
        documents.close("a")
        assertEquals(listOf("a1", "a2"), closed)
    }

    @Test fun aDocumentWhoseSizesFailIsClosed() {
        assertEquals(1, thing("ok").closingOnFailure { 1 })
        assertEquals(emptyList<String>(), closed)
        assertThrows(OutOfMemoryError::class.java) { thing("bad").closingOnFailure { throw OutOfMemoryError() } }
        assertEquals(listOf("bad"), closed)
    }

    @Test fun aSecondDeathRightAfterReopeningIsFinal() {
        var now = 0L
        val recovery = PdfRecovery { now }
        recovery.opened()
        now = 100
        assertTrue(recovery.lost()) // the first one, however soon
        recovery.opened()
        now += PdfRecovery.LOOP_MS - 1
        assertFalse(recovery.lost())
        recovery.reset() // "Try again"
        recovery.opened()
        assertTrue(recovery.lost())
        // Much later it is opened again.
        recovery.opened()
        now += PdfRecovery.LOOP_MS
        assertTrue(recovery.lost())
    }
}

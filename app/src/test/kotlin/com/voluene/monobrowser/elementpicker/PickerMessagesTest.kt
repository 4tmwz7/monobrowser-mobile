package com.voluene.monobrowser.elementpicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerMessagesTest {
    private val token = "tok-123"
    private fun msg(t: String = "sel", k: String = token, c: String) = """{"t":"$t","k":"$k","c":$c}"""

    @Test fun parsesAChain() {
        val c = """[{"tag":"P","id":"x","cl":["a","b"],"a":{"data-testid":"t","evil":"y"},"n":2,"s":3},{"tag":"div","id":"","cl":[],"a":{},"n":1,"s":1}]"""
        val picked = PickerMessages.parseSelection(msg(c = c), token)!!
        assertEquals(2, picked.chain.size)
        with(picked.chain[0]) {
            assertEquals("p", tag); assertEquals("x", id); assertEquals(listOf("a", "b"), classes)
            assertEquals(mapOf("data-testid" to "t"), attrs); assertEquals(2, nth); assertEquals(3, sameTag)
        }
    }

    @Test fun rejectsAWrongTokenOrType() {
        val c = """[{"tag":"p"}]"""
        assertNull(PickerMessages.parseSelection(msg(k = "other", c = c), token))
        assertNull(PickerMessages.parseSelection(msg(t = "tap", c = c), token))
        assertNull(PickerMessages.parseSelection(msg(c = c), ""))
        assertNotNull(PickerMessages.parseSelection(msg(c = c), token))
    }

    @Test fun rejectsMalformedAndOversizedChains() {
        assertNull(PickerMessages.parseSelection(null, token))
        assertNull(PickerMessages.parseSelection("not json", token))
        assertNull(PickerMessages.parseSelection(msg(c = "[]"), token))
        assertNull(PickerMessages.parseSelection(msg(c = "[1]"), token))
        assertNull(PickerMessages.parseSelection(msg(c = """[{"id":"x"}]"""), token))
        val tooMany = (0 until ElementSelector.MAX_CHAIN + 1).joinToString(",", "[", "]") { """{"tag":"div"}""" }
        assertNull(PickerMessages.parseSelection(msg(c = tooMany), token))
        assertNull(PickerMessages.parseSelection("x".repeat(70_000), token))
    }

    @Test fun clampsNumbers() {
        val p = PickerMessages.parseSelection(msg(c = """[{"tag":"p","n":-5,"s":99999999}]"""), token)!!
        assertEquals(1, p.chain[0].nth)
        assertEquals(9999, p.chain[0].sameTag)
    }

    @Test fun parsesTheTestAnswer() {
        assertEquals(2, PickerMessages.parseTest("2", 5))
        assertEquals(0, PickerMessages.parseTest("\"0\"", 5))
        assertEquals(-1, PickerMessages.parseTest("-1", 5))
        assertEquals(-1, PickerMessages.parseTest("5", 5))
        assertEquals(-1, PickerMessages.parseTest("null", 5))
        assertEquals(-1, PickerMessages.parseTest(null, 5))
    }

    @Test fun jsStringEscapes() {
        assertEquals("\"a\\\"b\\\\c\\n\"", PickerMessages.jsString("a\"b\\c\n"))
        assertEquals("\"\\u003c/script>\"", PickerMessages.jsString("</script>"))
        assertEquals("\"\\u2028\"", PickerMessages.jsString("\u2028"))
        assertEquals("\"[\\\"a b\\\",\\\".c\\\"]\"", PickerMessages.candidatesArg(listOf("a b", ".c")))
    }

    @Test fun scriptHasItsPlaceholdersFilled() {
        val js = PickerScript.SCRIPT
        assertFalse(js.contains("@ATTRS@") || js.contains("@MAXC@"))
        assertTrue(js.contains("'data-testid'"))
        assertTrue(js.contains("window.__monoPickBridge"))
        assertEquals("(window.__monoPick?window.__monoPick.test(0,\"x\"):-1)", PickerScript.call("test", "0", "\"x\""))
    }
}

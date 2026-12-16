package com.voluene.monobrowser.elementpicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerMessagesTest {
    private val token = "tok-123"
    private fun msg(t: String = "sel", k: String = token, c: String, r: String = "") = """{"t":"$t","k":"$k",${if (r.isEmpty()) "" else "\"r\":$r,"}"c":$c}"""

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
        assertNull(PickerMessages.parseSelection("x".repeat(210_000), token))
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

    @Test fun readsWhetherTheChainIsRooted() {
        val c = """[{"tag":"p"}]"""
        assertTrue(PickerMessages.parseSelection(msg(c = c, r = "1"), token)!!.rooted)
        assertFalse(PickerMessages.parseSelection(msg(c = c, r = "0"), token)!!.rooted)
        assertTrue(PickerMessages.parseSelection(msg(c = c), token)!!.rooted)
    }

    @Test fun scriptHasItsPlaceholdersFilled() {
        val js = PickerScript.script("k3y")
        assertFalse(js.contains("@ATTRS@") || js.contains("@MAXC@") || js.contains("@API@") || js.contains("@KEY@") || js.contains("@BRIDGE@"))
        assertTrue(js.contains("'data-testid'"))
        // Strict: page code the script calls cannot walk `caller.arguments` to the key or the token.
        assertTrue(js.startsWith("(function(){'use strict';"))
        assertTrue(js.contains("NAME='__monoPickApi'") && js.contains("KEY='k3y'"))
        assertTrue(js.contains("__monoPickBridge"))
        // The page cannot replace the entry point, and nothing else is stored on `window`.
        assertTrue(js.contains("defProp(win,NAME,{value:api,configurable:false,enumerable:false,writable:false})"))
        // Untrusted events are ignored; the token never goes through JSON.stringify.
        assertTrue(js.contains("gTrusted(e)"))
        assertFalse(js.contains("stringify({"))
        // Event listeners are attached lazily on start() and detached on stop() rather than eagerly at document-start.
        assertTrue(js.contains("removeEventListener"))
        assertTrue(js.contains("listen(true)"))
        assertTrue(js.contains("listen(false)"))
        assertEquals(
            "(typeof window.__monoPickApi==='function'?window.__monoPickApi(\"k3y\",'test',0,\"x\"):-1)",
            PickerScript.call("k3y", "test", "0", "\"x\""),
        )
        assertEquals("(typeof window.__monoPickApi==='function'?window.__monoPickApi(\"k3y\",'stop'):-1)", PickerScript.call("k3y", "stop"))
    }
}

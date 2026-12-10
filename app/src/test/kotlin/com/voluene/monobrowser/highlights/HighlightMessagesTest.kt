package com.voluene.monobrowser.highlights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HighlightMessagesTest {
    /** What evaluateJavascript returns for a JS string: JSON-quoted. */
    private fun js(json: String) = HighlightMessages.jsString(json)

    @Test fun captureOk() {
        val r = HighlightMessages.parseCapture(js("{\"ok\":true,\"q\":\"  some   quote \",\"p\":\"before \",\"s\":\" after\"}"))
        assertEquals(HighlightCapture.Ok("some quote", "before ", " after"), r)
    }

    @Test fun captureFailuresMapToReasons() {
        fun reason(e: String) = (HighlightMessages.parseCapture(js("{\"ok\":false,\"e\":\"$e\"}")) as HighlightCapture.Failed).reason
        assertEquals(HighlightCapture.Reason.EMPTY, reason("empty"))
        assertEquals(HighlightCapture.Reason.UNSUPPORTED, reason("unsupported"))
        assertEquals(HighlightCapture.Reason.TOO_LONG, reason("long"))
        assertEquals(HighlightCapture.Reason.EDITABLE, reason("editable"))
        assertEquals(HighlightCapture.Reason.UNKNOWN, reason("whatever"))
    }

    @Test fun captureRejectsGarbageAndOversizedAnswers() {
        val unknown = HighlightCapture.Failed(HighlightCapture.Reason.UNKNOWN)
        assertEquals(unknown, HighlightMessages.parseCapture(null))
        assertEquals(unknown, HighlightMessages.parseCapture("null"))
        assertEquals(unknown, HighlightMessages.parseCapture("{\"ok\":true,\"q\":\"x\"}")) // not a JS string
        assertEquals(unknown, HighlightMessages.parseCapture(js("not json")))
        assertEquals(unknown, HighlightMessages.parseCapture(js("[1,2]")))
        assertEquals(HighlightCapture.Failed(HighlightCapture.Reason.EMPTY), HighlightMessages.parseCapture(js("{\"ok\":true,\"q\":\"   \"}")))
        assertEquals(HighlightCapture.Failed(HighlightCapture.Reason.EMPTY), HighlightMessages.parseCapture(js("{\"ok\":true,\"q\":5}")))
        val long = "x".repeat(HighlightOps.MAX_QUOTE + 1)
        assertEquals(HighlightCapture.Failed(HighlightCapture.Reason.TOO_LONG), HighlightMessages.parseCapture(js("{\"ok\":true,\"q\":\"$long\"}")))
        assertEquals(unknown, HighlightMessages.parseCapture("\"" + "x".repeat(40_000) + "\""))
    }

    @Test fun captureCutsContext() {
        val ctx = "c".repeat(500)
        val r = HighlightMessages.parseCapture(js("{\"ok\":true,\"q\":\"q\",\"p\":\"$ctx\",\"s\":\"$ctx\"}")) as HighlightCapture.Ok
        assertEquals(HighlightOps.MAX_CONTEXT, r.prefix.length)
        assertEquals(HighlightOps.MAX_CONTEXT, r.suffix.length)
    }

    @Test fun tapNeedsTheRightShapeAndASafeId() {
        assertEquals("h1abc", HighlightMessages.parseTap("{\"t\":\"tap\",\"id\":\"h1abc\"}"))
        assertNull(HighlightMessages.parseTap("{\"t\":\"tap\",\"id\":\"a\\\"b\"}"))
        assertNull(HighlightMessages.parseTap("{\"t\":\"other\",\"id\":\"h1\"}"))
        assertNull(HighlightMessages.parseTap("{\"t\":\"tap\",\"id\":5}"))
        assertNull(HighlightMessages.parseTap("{\"t\":\"tap\"}"))
        assertNull(HighlightMessages.parseTap("tap"))
        assertNull(HighlightMessages.parseTap(null))
        assertNull(HighlightMessages.parseTap("{\"t\":\"tap\",\"id\":\"" + "x".repeat(10_000) + "\"}"))
    }

    @Test fun applyCallEscapesEverythingIntoOneStringLiteral() {
        val nasty = "quote \" ' \\ </script> \n   end"
        val call = HighlightMessages.applyCall(listOf(Highlight("h1", nasty, "p\"", "s", "a note")))
        assertTrue(call.startsWith("window.__monoHl&&window.__monoHl.apply(\""))
        assertTrue(call.endsWith("\")"))
        assertFalse("raw newline must not appear", call.contains("\n"))
        assertTrue(call.contains("\\\\\\\"")) // the quote is escaped twice: once in the inner JSON, once as a JS literal
        assertTrue(call.contains("\\\"n\\\":true"))
    }

    @Test fun noteFlagIsOnlyAboutBlankness() {
        assertTrue(HighlightMessages.applyCall(listOf(Highlight("h1", "q", note = "  "))).contains("\\\"n\\\":false"))
    }

    @Test fun callsRefuseUnsafeIds() {
        assertEquals("window.__monoHl&&window.__monoHl.remove(\"h1\")", HighlightMessages.call("remove", "h1"))
        assertEquals("window.__monoHl&&window.__monoHl.mark(\"h1\",true)", HighlightMessages.call("mark", "h1", "true"))
        var failed = false
        try { HighlightMessages.call("remove", "h1\");alert(1);(\"") } catch (e: IllegalArgumentException) { failed = true }
        assertTrue(failed)
    }
}

class HighlightScriptTest {
    @Test fun scriptIsFilledInAndSelfContained() {
        val s = HighlightScript.SCRIPT
        assertFalse("template markers left", s.contains("@"))
        assertTrue(s.contains("MAXQ=${HighlightOps.MAX_QUOTE},CTX=${HighlightScript.CONTEXT}"))
        assertFalse(s.contains("\n"))
        assertTrue(s.startsWith("(function(){try{"))
        assertTrue(s.contains("window.__monoHlBridge"))
        // top frame only, defined once, immediately snapshots selection and starts listening
        assertTrue(s.contains("window.top!==window||window.__monoHl"))
        assertTrue(s.contains("snap:function(){listen();snap()}"))
        assertTrue(s.contains("listen();snap();"))
    }

    @Test fun contextFitsTheStoredLimit() {
        assertTrue(HighlightScript.CONTEXT <= HighlightOps.MAX_CONTEXT)
    }
}

package com.voluene.monobrowser.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CosmeticScriptTest {
    @Test fun jsStringEscapes() {
        assertEquals("\"a\\\"b\\\\c\\n\"", CosmeticScript.jsString("a\"b\\c\n"))
        assertEquals("\"\\u003c/style>\"", CosmeticScript.jsString("</style>"))
        assertEquals("\"\\u2028\"", CosmeticScript.jsString("\u2028"))
        assertEquals("\"\\u0001\"", CosmeticScript.jsString("\u0001"))
    }

    @Test fun injectEmbedsEscapedCss() {
        val js = CosmeticScript.inject(".ad{display:none!important}\n")
        assertTrue(js.contains("\".ad{display:none!important}\\n\""))
        assertTrue(js.contains("adoptedStyleSheets"))
    }

    @Test fun documentStartUsesBridge() {
        val js = CosmeticScript.DOCUMENT_START
        assertTrue(js.contains("window.MonoAdblock"))
        assertTrue(js.contains("cosmeticStart(href)"))
        assertTrue(js.contains("cosmeticCss(href)"))
        assertTrue(js.contains("genericCss(href"))
        assertTrue(js.contains("genSheet.insertRule"))
        assertTrue(js.contains("queueAttr"))
        assertTrue(js.contains("queueSub"))
        assertTrue(js.contains("if (genericHide) return;"))
        assertTrue(js.contains(CosmeticScript.GENERIC_BRIDGE))
        assertTrue(js.contains("requestIdleCallback"))
        assertTrue(js.contains("firstElementChild"))
        assertTrue(js.contains("isConnected"))
        assertTrue(js.contains("pendingChunks"))
        assertFalse(js.contains("\$BRIDGE_NAME"))
        assertFalse(js.contains("\$GENERIC_BRIDGE"))
        for ((open, close) in listOf('(' to ')', '{' to '}', '[' to ']')) {
            assertEquals("$open$close", js.count { it == open }, js.count { it == close })
        }
    }

    @Test fun documentStartRunsScriptletsFirstAndFallsBackWhenEvalIsBlocked() {
        val js = CosmeticScript.DOCUMENT_START
        assertTrue(js.contains("b.cosmeticStart(href)"))
        assertTrue(js.contains("b.injectedScript(href)"))
        // Indirect eval (global scope, the page's own world), not `new Function` and not a <script> element.
        assertTrue(js.contains("(0, eval)("))
        // CSP without unsafe-eval: only the main frame asks the bridge to run them instead.
        assertTrue(js.contains("window === window.top && b.scriptletsRefused"))
        assertTrue(js.indexOf("(0, eval)(") in 0 until js.indexOf("applyInitial(initialCss)"))
    }

    @Test fun wrapScriptletsKeepsHelpersLocalAndSilencesFailures() {
        val wrapped = CosmeticScript.wrapScriptlets("function f(){}\nf();")
        assertTrue(wrapped.startsWith("(function(){try{"))
        assertTrue(wrapped.contains("function f(){}\nf();"))
        assertTrue(wrapped.endsWith("}catch(e){}})();"))
    }
}

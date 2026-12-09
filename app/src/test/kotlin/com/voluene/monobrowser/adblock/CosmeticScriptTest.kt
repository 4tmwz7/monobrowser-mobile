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
        assertTrue(js.contains("cosmeticCss(href)"))
        assertTrue(js.contains("genericCss(href"))
        assertFalse(js.contains("\$BRIDGE_NAME"))
    }

    @Test fun documentStartRunsScriptletsFirstAndFallsBackWhenEvalIsBlocked() {
        val js = CosmeticScript.DOCUMENT_START
        assertTrue(js.contains("b.injectedScript(href)"))
        // Indirect eval (global scope, the page's own world), not `new Function` and not a <script> element.
        assertTrue(js.contains("(0, eval)("))
        // CSP without unsafe-eval: only the main frame asks the bridge to run them instead.
        assertTrue(js.contains("window === window.top && b.scriptletsRefused"))
        assertTrue(js.indexOf("b.injectedScript(href)") in 0 until js.indexOf("apply(b.cosmeticCss(href))"))
    }

    @Test fun wrapScriptletsKeepsHelpersLocalAndSilencesFailures() {
        val wrapped = CosmeticScript.wrapScriptlets("function f(){}\nf();")
        assertTrue(wrapped.startsWith("(function(){try{"))
        assertTrue(wrapped.contains("function f(){}\nf();"))
        assertTrue(wrapped.endsWith("}catch(e){}})();"))
    }
}

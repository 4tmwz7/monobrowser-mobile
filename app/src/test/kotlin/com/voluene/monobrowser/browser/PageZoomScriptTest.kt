package com.voluene.monobrowser.browser

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageZoomScriptTest {
    @Test fun noSitesNoScript() {
        assertNull(PageZoomScript.documentStart(emptyMap()))
    }

    @Test fun documentStartCarriesTheSitesAndOnlyZoomsTheMainFrame() {
        val script = PageZoomScript.documentStart(mapOf("example.com" to 50, "youtube.com" to 175))!!
        assertTrue(script.contains(""""example.com":50"""))
        assertTrue(script.contains(""""youtube.com":175"""))
        assertTrue(script.contains("window.top!==window"))
        assertTrue(script.contains("setProperty('zoom',s.l,'important')"))
        // A page at 100 % is left alone.
        assertTrue(script.contains("m[h]===100"))
    }

    @Test fun liveScriptSetsThePercentAndNeverTouchesAPageWithoutZoomAt100() {
        val script = PageZoomScript.apply(67)
        assertTrue(script.contains("var p=67,"))
        // Nothing was set before and the new value is 100: return before anything is created or changed.
        assertTrue(script.contains("if(!s){if(p===100)return;"))
        assertTrue(script.startsWith("(function(){try{") && script.endsWith("}catch(e){}})()")) // one IIFE, an expression
    }

    @Test fun theStyleObserverAlsoStartsWhenTheRootAppearsLater() {
        // At document start there is no root element yet: the waiting observer attaches the style observer once it exists.
        val script = PageZoomScript.apply(150)
        assertTrue(script.contains("function watch()"))
        assertTrue(script.contains("s.w=null;watch()"))
    }

    @Test fun aResetPutsBackThePagesOwnZoomInsteadOfDeletingIt() {
        val script = PageZoomScript.apply(100)
        assertTrue(script.contains("s.b=[v,r]")) // what the page had is remembered before the first change
        assertTrue(script.contains("e.style.setProperty('zoom',s.b[0],s.b[1])"))
    }
}

package com.voluene.monobrowser.cost

import com.voluene.monobrowser.settings.SettingsCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CostSettingsAndScriptTest {
    @Test fun measuringAndThrottlingAreOnByDefaultAndOldSettingsFilesGetThat() {
        val old = SettingsCodec.decode("""{"version":1,"adblockEnabled":false}""")!!
        assertTrue(old.pageCostEnabled)
        assertTrue(old.throttleBackgroundTabs)
        val off = SettingsCodec.decode(SettingsCodec.encode(old.copy(throttleBackgroundTabs = false, pageCostEnabled = false)))!!
        assertFalse(off.pageCostEnabled)
        assertFalse(off.throttleBackgroundTabs)
    }

    @Test fun theScriptUsesTheBridgeAndIsBalanced() {
        val js = CostScript.SOURCE
        assertTrue(js.contains("w.${CostScript.BRIDGE}"))
        assertFalse(js.contains("$"))
        for ((open, close) in listOf('(' to ')', '{' to '}', '[' to ']')) {
            assertEquals("$open$close", js.count { it == open }, js.count { it == close })
        }
        // Everything the app relies on is there.
        for (needle in listOf("longtask", "long-animation-frame", "transferSize", "__monoSlow", "pagehide", "visibilitychange", "B.report", CostScript.MSG_BRIDGE, "postMessage", "runSt")) {
            assertTrue(needle, js.contains(needle))
        }
        // requestAnimationFrame counts callbacks only when they actually execute (not cancelled/unfired ones).
        assertTrue(js.contains("return oraf.call(w,function(t){S.fr++;return f(t)})"))
    }

    @Test fun aReportOfTheScriptsShapeIsAcceptedWithinTheSizeLimit() {
        val longest = """{"d":"${"x".repeat(40)}","t":999999999999,"top":1,"h":"${"h".repeat(253)}","hid":1,"end":1,"k":999999999999,"e":999999999999,"n":999999999999,"lt":999999999999,"lo":999999999999,"f":999999999999,"fr":999999999999,"v":999999999999,"a":999999999999,"iv":99999}"""
        assertTrue(longest.length <= PageReport.MAX_JSON_CHARS)
    }
}

package com.voluene.monobrowser.cost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PageReportTest {
    @Test fun parsesWhatTheScriptSends() {
        val r = PageReport.parse("""{"d":"abc123","t":5012,"top":1,"h":"Example.COM","hid":1,"end":0,"k":1000,"e":45000,"n":7,"lt":120,"lo":300,"f":20,"fr":3,"v":0,"a":0,"iv":2}""")!!
        assertEquals("abc123", r.doc)
        assertEquals("example.com", r.host)
        assertEquals(1, r.hidden)
        assertEquals(45_000, r.estBytes)
        assertEquals(300, r.taskMs) // the larger of long tasks and long animation frames
        assertEquals(2, r.intervals)
    }

    @Test fun ignoresUnknownFieldsAndMissingOnes() {
        val r = PageReport.parse("""{"d":"x","t":1,"zzz":5}""")!!
        assertEquals(0, r.knownBytes)
        assertEquals(0, r.top)
    }

    @Test fun rejectsGarbage() {
        assertNull(PageReport.parse(""))
        assertNull(PageReport.parse("not json"))
        assertNull(PageReport.parse("""{"t":1}""")) // no document id
        assertNull(PageReport.parse("""{"d":"${"x".repeat(41)}"}"""))
        assertNull(PageReport.parse("""{"d":"a","h":"${"y".repeat(PageReport.MAX_JSON_CHARS)}"}"""))
    }

    @Test fun clampsNumbersAPageCouldLieAbout() {
        val r = PageReport.parse("""{"d":"a","t":-5,"k":-100,"e":999999999999999999,"f":-1,"iv":-3}""")!!
        assertEquals(0, r.uptimeMs)
        assertEquals(0, r.knownBytes)
        assertEquals(1_000_000_000_000L, r.estBytes)
        assertEquals(0, r.fires)
        assertEquals(0, r.intervals)
        assertNotNull(r)
    }
}

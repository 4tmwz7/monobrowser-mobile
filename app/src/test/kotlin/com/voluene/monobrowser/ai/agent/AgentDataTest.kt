package com.voluene.monobrowser.ai.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentDataTest {
    @Test fun userDetailsExposeOnlyFilledKeys() {
        val d = UserDetails(name = " Jan ", email = "", phone = "123", address = "  ")
        assertEquals(listOf("name", "phone"), d.keys)
        assertEquals("Jan", d.value("name"))
        assertNull(d.value("email"))
        assertNull(d.value("unknown"))
        assertTrue(UserDetails().isEmpty)
    }

    @Test fun userDetailsRoundTripAndSanitize() {
        val d = UserDetails(name = "Jan\u0000 Kowalski", email = "j@x.pl", phone = "1".repeat(500), address = "ul. A 1\nWarszawa")
        val back = UserDetailsCodec.decode(UserDetailsCodec.encode(d))!!
        assertEquals("Jan Kowalski", back.name)
        assertEquals(UserDetails.MAX_CHARS, back.phone.length)
        assertEquals("ul. A 1 Warszawa", back.address)
        assertNull(UserDetailsCodec.decode("not json"))
        assertEquals(UserDetails(name = "x"), UserDetailsCodec.decode("""{"name":"x","extra":1}"""))
    }

    @Test fun scriptResultsAreReadWhateverTheQuoting() {
        // evaluateJavascript returns the string result as a JSON string literal.
        val inner = """{"kind":"prices","columns":["name","price"],"rows":[["Phone A","1 299 zł"],["","  "],["Phone B","999 zł"]]}"""
        val raw = kotlinx.serialization.json.JsonPrimitive(inner).toString()
        val table = AgentScripts.parseTable(raw)!!
        assertEquals(listOf("name", "price"), table.columns)
        assertEquals(2, table.rows.size)
        assertEquals(table, AgentScripts.parseTable(inner))
        assertNull(AgentScripts.parseTable("null"))
        assertNull(AgentScripts.parseTable(null))
        assertNull(AgentScripts.parseTable("\"{\\\"rows\\\":[]}\""))
    }

    @Test fun fieldResultsAreRead() {
        val inner = """[{"k":"f1","l":"Email","t":"email","f":false,"s":"email|email","a":"email"},{"k":"f2","l":"Note","t":"textarea","f":true,"s":"n|textarea","a":""},{"x":1}]"""
        val fields = AgentScripts.parseFields(kotlinx.serialization.json.JsonPrimitive(inner).toString())!!
        assertEquals(2, fields.size)
        assertEquals(FormField("f1", "Email", "email", false, "email|email", "email"), fields[0])
        assertTrue(fields[1].filled)
        assertNull(AgentScripts.parseFields("null"))
    }

    @Test fun fillCountIsRead() {
        assertEquals(2, AgentScripts.parseCount("2"))
        assertEquals(0, AgentScripts.parseCount(null))
        assertEquals(0, AgentScripts.parseCount("\"x\""))
    }

    @Test fun theFillScriptCarriesTheValuesAsJsonAndNeverSubmits() {
        val script = AgentScripts.fill(listOf(FormValue("f1", "n|text", "O'Brien \"quote\"   </script>")))
        assertTrue(script.contains("\\\"quote\\\""))
        assertFalse(script.contains(" "))
        for (forbidden in listOf(".submit(", ".click(", "requestSubmit", "dispatchEvent(new KeyboardEvent", "keydown", "keypress", "focus(")) {
            assertFalse(forbidden, script.contains(forbidden))
        }
        assertTrue(script.contains("'input'") && script.contains("'change'"))
    }

    @Test fun tablesAndPriceScriptsStayReadOnly() {
        for (script in listOf(AgentScripts.table(true), AgentScripts.table(false), AgentScripts.FIELDS)) {
            for (forbidden in listOf(".submit(", ".click(", ".value =", "location", "fetch(", "XMLHttpRequest")) {
                assertFalse(forbidden, script.contains(forbidden))
            }
        }
        assertTrue(AgentScripts.table(true).trimEnd().endsWith("(true)"))
        assertTrue(AgentScripts.table(false).trimEnd().endsWith("(false)"))
    }

    @Test fun answerMarkdownJoinsTextAndTable() {
        val a = AgentAnswer("Best: B", TableData(listOf("S", "P"), listOf(listOf("A", "1"))))
        assertEquals("Best: B\n\n| S | P |\n| --- | --- |\n| A | 1 |", a.toMarkdown())
        assertEquals("only text", AgentAnswer("only text").toMarkdown())
    }
}

package com.voluene.monobrowser.ai.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentParserTest {
    private fun call(raw: String) = AgentParser.parse(raw) as ParsedAction.Call

    @Test fun plainJson() {
        val c = call("""{"tool":"read_tab","id":3}""")
        assertEquals("read_tab", c.tool)
        assertEquals(3L, c.args.long("id"))
        assertNull(c.note)
    }

    @Test fun codeFenceAndProseAroundTheObject() {
        val c = call("Sure, I will look.\n```json\n{\"tool\": \"list_tabs\", \"all\": true}\n```\nDone.")
        assertEquals("list_tabs", c.tool)
        assertEquals(true, c.args.bool("all"))
    }

    @Test fun singleAndCurlyQuotesUnquotedKeysAndTrailingCommas() {
        assertEquals("read_tab", call("{'tool': 'read_tab', 'id': 4,}").tool)
        assertEquals(4L, call("{tool: read_tab, id: 4}").args.long("id"))
        val curly = call("{“tool”: “search_notes”, “query”: “faktura”}")
        assertEquals("search_notes", curly.tool)
        assertEquals("faktura", curly.args.str("query"))
    }

    @Test fun cutOffOutputIsClosed() {
        val c = call("""{"tool":"close_tabs","ids":[3,5""")
        assertEquals("close_tabs", c.tool)
        assertEquals(listOf(3L, 5L), c.args.longs("ids"))
        val cutString = call("""{"tool":"answer","text":"The cheapest is tab 3 for 5""")
        assertEquals("The cheapest is tab 3 for 5", cutString.args.str("text"))
    }

    @Test fun missingCommasAndUnescapedQuotesInsideText() {
        val c = call("{\"tool\":\"answer\"\n\"text\":\"He said \"hi\" and left\"}")
        assertEquals("answer", c.tool)
        assertEquals("He said \"hi\" and left", c.args.str("text"))
    }

    @Test fun argumentsMayBeNestedAndTheNoteIsKept() {
        val c = call("""{"action":"read-tab","args":{"id":"7"},"note":"price 5"}""")
        assertEquals("read_tab", c.tool)
        assertEquals(7L, c.args.long("id"))
        assertEquals("price 5", c.note)
        assertEquals("find_in_page", call("""{"tool":{"name":"find_in_page"},"query":"x"}""").tool)
    }

    @Test fun onlyTheFirstActionCounts() {
        val c = call("""{"tool":"list_tabs"} then {"tool":"close_tabs","ids":[1]}""")
        assertEquals("list_tabs", c.tool)
    }

    @Test fun idsInAnyShape() {
        assertEquals(listOf(1L, 2L), call("""{"tool":"close_tabs","ids":"1, 2"}""").args.longs("ids"))
        assertEquals(listOf(9L), call("""{"tool":"close_tabs","id":9}""").args.longs("ids", "id"))
        assertEquals(listOf(1L, 2L), call("""{"tool":"close_tabs","ids":["#1","2"]}""").args.longs("ids"))
    }

    @Test fun notActionsAreInvalid() {
        assertTrue(AgentParser.parse("I think we should close the tabs.") is ParsedAction.Invalid)
        assertTrue(AgentParser.parse("") is ParsedAction.Invalid)
        assertTrue(AgentParser.parse("""{"id": 3}""") is ParsedAction.Invalid)
        assertTrue(AgentParser.parse("{{{{") is ParsedAction.Invalid)
    }

    @Test fun deepNestingAndHugeInputDoNotCrash() {
        AgentParser.parse("{\"tool\":\"x\",\"a\":" + "[".repeat(5000))
        AgentParser.parse("{" + "\"a\":1,".repeat(100000))
    }

    @Test fun toolNamesAreNormalized() {
        assertEquals("read_tab", AgentParser.normalizeTool(" Read Tab() "))
        assertEquals("close_tabs", AgentParser.normalizeTool("close-tabs"))
    }

    @Test fun answerWithTable() {
        val c = call("""{"tool":"answer","text":"Tab 2 is cheaper","table":{"columns":["Shop","Price"],"rows":[["A","10 zł"],["B","12 zł"]]}}""")
        val table = AnswerTable.parse(c.args["table"])!!
        assertEquals(listOf("Shop", "Price"), table.columns)
        assertEquals(2, table.rows.size)
    }

    @Test fun answerTableFromObjectRows() {
        val c = call("""{"tool":"answer","text":"x","table":{"rows":[{"shop":"A","price":"10"},{"shop":"B","price":"12"}]}}""")
        val table = AnswerTable.parse(c.args["table"])!!
        assertEquals(listOf("shop", "price"), table.columns)
        assertEquals(listOf("B", "12"), table.rows[1])
    }
}

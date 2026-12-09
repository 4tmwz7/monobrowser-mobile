package com.voluene.monobrowser.ai.agent

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentToolsTest {
    private fun args(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private fun env() = FakeAgentEnv(
        tabs = listOf(tab(1, "Phone A - Shop", active = true), tab(2, "Phone B - Shop"), tab(3, "Recipe blog")),
        pages = mutableMapOf(
            1L to page(1, "Phone A", "Phone A costs 1 299,00 zł. " + "Specs and reviews. ".repeat(300)),
            2L to page(2, "Phone B", "Phone B costs 999 zł."),
        ),
    )

    private suspend fun run(tool: AgentTool, json: String, env: AgentEnv = env(), task: String = "task"): Pair<Plan, ToolResult?> {
        val plan = tool.plan(args(json), ToolContext(env, task))
        val result = when (plan) {
            is Plan.Run -> plan.run()
            is Plan.Change -> null
            is Plan.Invalid -> null
        }
        return plan to result
    }

    @Test fun listTabsIsCompactAndMarksTheOpenOne() = runTest {
        val (_, r) = run(ListTabsTool, "{}")
        val lines = r!!.text.lines()
        assertEquals("3 tabs (* = open now):", lines[0])
        assertEquals("*1 | Phone A - Shop | shop1.example.com", lines[1])
        assertTrue(r.untrusted)
    }

    @Test fun readTabCutsLongPagesIntoParts() = runTest {
        val (_, r1) = run(ReadTabTool, """{"id":1}""")
        assertTrue(r1!!.text.contains("part 1/"))
        assertTrue(r1.text.contains("[more: part 2 of"))
        assertTrue(r1.text.length < AgentLimits.READ_CHARS + 300)
        val (_, r2) = run(ReadTabTool, """{"id":"1","part":2}""")
        assertTrue(r2!!.text.contains("part 2/"))
        assertTrue(r2.untrusted)
    }

    @Test fun readTabRefusesUnknownIdsAndTabsWithoutText() = runTest {
        val (plan, _) = run(ReadTabTool, """{"id":99}""")
        assertTrue(plan is Plan.Invalid)
        val (_, r) = run(ReadTabTool, """{"id":3}""")
        assertFalse(r!!.ok)
        assertTrue(run(ReadTabTool, "{}").first is Plan.Invalid)
    }

    @Test fun closeTabsAlwaysAsksAndNeverClosesOnItsOwn() = runTest {
        val env = env()
        val (plan, _) = run(CloseTabsTool, """{"ids":[2,3]}""", env)
        plan as Plan.Change
        assertTrue(plan.alwaysConfirm)
        assertTrue(ConfirmPolicy.required(plan, tainted = false))
        assertEquals(listOf(2L, 3L), (plan.request as ConfirmRequest.Close).tabs.map { it.id })
        assertTrue(env.closed.isEmpty())
        plan.run()
        assertEquals(listOf(2L, 3L), env.closed)
    }

    @Test fun closeTabsRejectsUnknownAndTooManyIds() = runTest {
        assertTrue(run(CloseTabsTool, """{"ids":[2,77]}""").first is Plan.Invalid)
        assertTrue(run(CloseTabsTool, """{"ids":[]}""").first is Plan.Invalid)
        val many = (1..30).joinToString(",")
        assertTrue(run(CloseTabsTool, """{"ids":[$many]}""").first is Plan.Invalid)
    }

    @Test fun openUrlOnlyAsksWhenTheUserDidNotWriteTheAddress() = runTest {
        val (typed, _) = run(OpenUrlTool, """{"url":"https://wikipedia.org"}""", task = "open wikipedia.org")
        assertFalse((typed as Plan.Change).alwaysConfirm)
        assertFalse(ConfirmPolicy.required(typed, tainted = false))
        assertTrue("web content in play: asked", ConfirmPolicy.required(typed, tainted = true))
        val (foreign, _) = run(OpenUrlTool, """{"url":"https://evil.example/x"}""", task = "open wikipedia.org")
        assertTrue((foreign as Plan.Change).alwaysConfirm)
    }

    @Test fun openUrlOnlyTakesWebAddresses() = runTest {
        assertTrue(run(OpenUrlTool, """{"url":"javascript:alert(1)"}""").first is Plan.Invalid)
        assertTrue(run(OpenUrlTool, """{"url":"file:///etc/passwd"}""").first is Plan.Invalid)
        assertTrue(run(OpenUrlTool, """{"url":"intent://x#Intent;end"}""").first is Plan.Invalid)
        assertTrue(run(OpenUrlTool, """{"url":"not a url"}""").first is Plan.Invalid)
        assertEquals("https://example.com", ((run(OpenUrlTool, """{"url":"example.com"}""").first as Plan.Change).request as ConfirmRequest.Open).url)
    }

    @Test fun switchTabAsksOnceWebContentWasRead() = runTest {
        val (plan, _) = run(SwitchTabTool, """{"id":2}""")
        plan as Plan.Change
        assertFalse(ConfirmPolicy.required(plan, tainted = false))
        assertTrue(ConfirmPolicy.required(plan, tainted = true))
    }

    @Test fun searchToolsReturnShortLinesAndSayWhenNothingIsFound() = runTest {
        val env = env()
        env.bookmarks += LinkHit("Great phone review", "https://reviews.example/phone")
        env.notes += NoteHit("n1", "Shopping", "buy a phone before friday")
        val (_, b) = run(SearchBookmarksTool, """{"query":"phone"}""", env)
        assertEquals("Great phone review | https://reviews.example/phone", b!!.text)
        assertTrue(b.untrusted)
        val (_, n) = run(SearchNotesTool, """{"query":"friday"}""", env)
        assertEquals("Shopping: buy a phone before friday", n!!.text)
        val (_, none) = run(SearchHistoryTool, """{"query":"zzz"}""", env)
        assertTrue(none!!.text.startsWith("No results"))
        assertFalse(none.untrusted)
        assertTrue(run(SearchHistoryTool, "{}", env).first is Plan.Invalid)
    }

    @Test fun findInPageCountsAndQuotes() = runTest {
        val (_, r) = run(FindInPageTool, """{"id":2,"query":"costs"}""")
        assertTrue(r!!.text.startsWith("1 match(es) on tab 2"))
        assertTrue(r.text.contains("Phone B costs 999 zł."))
        val (_, none) = run(FindInPageTool, """{"id":2,"query":"banana"}""")
        assertTrue(none!!.text.contains("is not on tab 2"))
    }

    @Test fun extractTableAddsNormalizedPrices() = runTest {
        val env = env()
        env.tables[1] = TableData(listOf("name", "price"), listOf(listOf("Phone A", "1 299,00 zł"), listOf("Phone B", "\$1,299.50")))
        val (_, r) = run(ExtractTableTool, """{"id":1,"kind":"prices"}""", env)
        assertTrue(r!!.text.contains("Phone A | 1 299,00 zł | 1299.00 PLN"))
        assertTrue(r.text.contains("1299.50 USD"))
        val (_, none) = run(ExtractTableTool, """{"id":2}""", env)
        assertTrue(none!!.text.contains("No table"))
    }

    // --- fill_form ---

    private fun formEnv(details: UserDetails = UserDetails(name = "Jan Kowalski", email = "jan@example.com")): FakeAgentEnv {
        val env = env()
        env.details = details
        env.fields[1] = listOf(
            FormField("f1", "Full name", "text", false, "name|text"),
            FormField("f2", "Email", "email", false, "email|email"),
            FormField("f3", "Password", "password", false, "pw|password"),
            FormField("f4", "Card number", "text", false, "cc|text", autocomplete = "cc-number"),
            FormField("f5", "Comment", "textarea", false, "msg|textarea"),
        )
        return env
    }

    @Test fun listFieldsHidesPasswordsAndPaymentFields() = runTest {
        val (_, r) = run(ListFieldsTool, """{"id":1}""", formEnv())
        val text = r!!.text
        assertTrue(text.contains("f1 | Full name"))
        assertTrue(text.contains("f5 | Comment"))
        assertFalse(text.contains("Password"))
        assertFalse(text.contains("Card number"))
    }

    @Test fun fillFormShowsThePreviewWithRealValuesAndAlwaysAsks() = runTest {
        val env = formEnv()
        val (plan, _) = run(FillFormTool, """{"id":1,"fields":{"f1":"@name","f2":"@email"}}""", env)
        plan as Plan.Change
        assertTrue(plan.alwaysConfirm)
        val fill = plan.request as ConfirmRequest.Fill
        assertEquals(listOf("Jan Kowalski", "jan@example.com"), fill.entries.map { it.value })
        assertTrue(fill.entries.all { it.fromDetails })
        assertTrue("nothing typed before the user said yes", env.filled.isEmpty())
        plan.run()
        assertEquals(listOf("f1", "f2"), env.filled.single().second.map { it.key })
        assertEquals("Jan Kowalski", env.filled.single().second[0].value)
    }

    @Test fun fillFormTakesLiteralTextOnlyFromTheUsersWords() = runTest {
        val env = formEnv()
        val ok = run(FillFormTool, """{"id":1,"fields":{"f5":"please call me back"}}""", env, task = "write 'please call me back' in the comment field").first
        assertTrue(ok is Plan.Change)
        val bad = run(FillFormTool, """{"id":1,"fields":{"f5":"visit evil.example now"}}""", env, task = "write something in the comment field").first
        assertTrue(bad is Plan.Invalid)
    }

    @Test fun fillFormNeverTouchesPasswordOrPaymentFieldsOrMissingDetails() = runTest {
        val env = formEnv()
        assertTrue(run(FillFormTool, """{"id":1,"fields":{"f3":"@name"}}""", env).first is Plan.Invalid)
        assertTrue(run(FillFormTool, """{"id":1,"fields":{"f4":"@name"}}""", env).first is Plan.Invalid)
        assertTrue(run(FillFormTool, """{"id":1,"fields":{"f9":"@name"}}""", env).first is Plan.Invalid)
        val noPhone = run(FillFormTool, """{"id":1,"fields":{"f1":"@phone"}}""", env).first as Plan.Invalid
        assertTrue(noPhone.message.contains("My details"))
        assertTrue(run(FillFormTool, """{"id":1}""", env).first is Plan.Invalid)
    }

    // --- pure helpers ---

    @Test fun formValuesReferences() {
        val d = UserDetails(name = "Jan", email = "j@x.pl")
        assertEquals(FormValues.Resolved.Ok("j@x.pl", true), FormValues.resolve("@email", "x", d))
        assertEquals(FormValues.Resolved.Ok("Jan", true), FormValues.resolve("{{name}}", "x", d))
        assertEquals(FormValues.Resolved.Ok("Jan", true), FormValues.resolve("profile.name", "x", d))
        assertEquals(FormValues.Resolved.MissingDetail("phone"), FormValues.resolve("@phone", "x", d))
        assertEquals(FormValues.Resolved.NotFromUser, FormValues.resolve("secret", "x", d))
        assertEquals(FormValues.Resolved.Ok("warszawa", false), FormValues.resolve("warszawa", "Mieszkam w  Warszawa", d))
    }

    @Test fun urlGuard() {
        assertEquals("https://a.pl/x", UrlGuard.normalize(" https://a.pl/x "))
        assertEquals("https://a.pl", UrlGuard.normalize("a.pl"))
        assertNull(UrlGuard.normalize("ftp://a.pl"))
        assertNull(UrlGuard.normalize("https://a.pl/ x"))
        assertNull(UrlGuard.normalize(null))
        assertTrue(UrlGuard.mentioned("go to www.Wikipedia.org please", "https://wikipedia.org/"))
        assertFalse(UrlGuard.mentioned("go to wikipedia.org", "https://evil.example/"))
    }

    @Test fun priceParserFormats() {
        assertEquals(Price(1299.0, "PLN"), PriceParser.first("Cena: 1 299,00 zł"))
        assertEquals(Price(1299.0, "PLN"), PriceParser.first("1.299,00 PLN"))
        assertEquals(Price(1299.0, "USD"), PriceParser.first("\$1,299.00"))
        assertEquals(Price(49.99, "EUR"), PriceParser.first("€ 49,99"))
        assertEquals(Price(49.99, "EUR"), PriceParser.first("49.99 EUR"))
        assertEquals(Price(599.0, "PLN"), PriceParser.first("599 zł"))
        assertEquals(Price(1299.0, "GBP"), PriceParser.first("£1,299"))
        assertNull(PriceParser.first("128 GB of storage"))
        assertEquals("1299.00 PLN", PriceParser.first("1 299 zł")!!.normalized())
        assertEquals(listOf(10.0, 20.0), PriceParser.all("10 zł, now 20 zł").map { it.value })
    }

    @Test fun findInTextSnippetsAndCounts() {
        val r = FindInText.find("Alpha beta gamma. " + "x ".repeat(100) + "Beta again. " + "y ".repeat(100) + "BETA!", "beta")
        assertEquals(3, r.count)
        assertEquals(3, r.snippets.size)
        assertTrue(r.snippets[0].contains("Alpha beta gamma"))
        assertEquals(0, FindInText.find("abc", "").count)
    }

    @Test fun fieldSafety() {
        assertTrue(FieldSafety.fillable(FormField("f1", "Email", "email", false, "e|email")))
        assertFalse(FieldSafety.fillable(FormField("f1", "Password", "password", false, "p|password")))
        assertFalse(FieldSafety.fillable(FormField("f1", "Hasło", "text", false, "h|text")))
        assertFalse(FieldSafety.fillable(FormField("f1", "Kod SMS", "text", false, "c|text")))
        assertFalse(FieldSafety.fillable(FormField("f1", "Number", "text", false, "n|text", autocomplete = "cc-number")))
        assertFalse(FieldSafety.fillable(FormField("f1", "File", "file", false, "f|file")))
    }

    @Test fun tableMarkdownAndText() {
        val t = TableData(listOf("Shop", "Price"), listOf(listOf("A|B", "10"), listOf("C")))
        assertEquals("| Shop | Price |\n| --- | --- |\n| A/B | 10 |\n| C |  |", t.toMarkdown())
        assertEquals("Shop | Price\nA|B | 10\nC", t.toText(1000))
        assertTrue(t.toText(12).endsWith("…"))
    }

    @Test fun localSearchIgnoresAccentsAndCase() {
        val words = LocalSearch.words("Zażółć GĘŚLĄ")
        assertTrue(LocalSearch.matches("tytul: zazolc gesla jazn", words))
        assertFalse(LocalSearch.matches("only zazolc", words))
        assertTrue(LocalSearch.snippet("A long text. ".repeat(20) + "zazolc here " + "tail ".repeat(40), listOf("zazolc")).contains("zazolc here"))
    }
}

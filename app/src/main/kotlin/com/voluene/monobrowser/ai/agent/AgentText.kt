package com.voluene.monobrowser.ai.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A price found in text: [value] in the currency [currency] (`PLN`, `EUR`, `USD`, `GBP` ... or the symbol's name). */
data class Price(val value: Double, val currency: String) {
    /** `1299.00 PLN`: one fixed form, so that prices from different shops can be compared by eye. */
    fun normalized(): String = String.format(java.util.Locale.ROOT, "%.2f %s", value, currency)
}

/** Prices in the formats shops write them ("1 299,00 zł", "$1,299.00", "€ 49,99", "49.99 EUR"). Pure, unit-tested. */
object PriceParser {
    private const val CUR = "(?:zł|zl|PLN|€|EUR|\\$|USD|£|GBP|CHF|Kč|CZK|kr|SEK|NOK|DKK|Ft|HUF)"
    private const val NUM = "\\d{1,3}(?:[ \\u00a0\\u202f.,]\\d{3})+(?:[.,]\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?"
    private val AFTER = Regex("($NUM)\\s?($CUR)(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)
    private val BEFORE = Regex("(?<![\\p{L}\\d])($CUR)\\s?($NUM)", RegexOption.IGNORE_CASE)

    /** The first price in [text], or null. */
    fun first(text: String): Price? = all(text).firstOrNull()

    fun all(text: String): List<Price> {
        val found = ArrayList<Pair<Int, Price>>()
        for (m in AFTER.findAll(text)) number(m.groupValues[1])?.let { found += m.range.first to Price(it, currency(m.groupValues[2])) }
        for (m in BEFORE.findAll(text)) number(m.groupValues[2])?.let { found += m.range.first to Price(it, currency(m.groupValues[1])) }
        return found.sortedBy { it.first }.map { it.second }
    }

    private fun currency(symbol: String): String = when (symbol.lowercase()) {
        "zł", "zl", "pln" -> "PLN"
        "€", "eur" -> "EUR"
        "$", "usd" -> "USD"
        "£", "gbp" -> "GBP"
        "kč", "czk" -> "CZK"
        "ft", "huf" -> "HUF"
        else -> symbol.uppercase()
    }

    /** "1 299,00" / "1.299,00" / "1,299.00" / "1299" / "49,99" -> a number; null when it is not one. */
    internal fun number(raw: String): Double? {
        val text = raw.replace(Regex("[\\s\\u00a0\\u202f]"), "")
        val lastDot = text.lastIndexOf('.')
        val lastComma = text.lastIndexOf(',')
        val normalized = when {
            lastDot >= 0 && lastComma >= 0 -> {
                val decimal = if (lastDot > lastComma) '.' else ','
                val thousands = if (decimal == '.') ',' else '.'
                text.replace(thousands.toString(), "").replace(decimal, '.')
            }
            lastDot >= 0 || lastComma >= 0 -> {
                val sep = if (lastDot >= 0) '.' else ','
                val digitsAfter = text.length - text.lastIndexOf(sep) - 1
                val count = text.count { it == sep }
                // "1.299" and "1,299,000" are thousands; "49,99" and "0.5" are decimals.
                if (count > 1 || digitsAfter == 3) text.replace(sep.toString(), "") else text.replace(sep, '.')
            }
            else -> text
        }
        return normalized.toDoubleOrNull()?.takeIf { it >= 0 }
    }
}

/** Looking for a word on a page, from the page's text (no change to what the page shows). */
object FindInText {
    data class Result(val count: Int, val snippets: List<String>)

    private const val CONTEXT = 70
    private const val COUNT_CAP = 999

    fun find(text: String, query: String, maxSnippets: Int = AgentLimits.SNIPPETS): Result {
        val q = query.trim()
        if (q.isEmpty() || text.isEmpty()) return Result(0, emptyList())
        val regex = Regex(Regex.escape(q), RegexOption.IGNORE_CASE)
        var count = 0
        val snippets = ArrayList<String>()
        var lastEnd = -1
        for (m in regex.findAll(text)) {
            if (++count > COUNT_CAP) { count = COUNT_CAP; break }
            // Matches close together share one snippet.
            if (snippets.size >= maxSnippets || m.range.first < lastEnd) continue
            val from = (m.range.first - CONTEXT).coerceAtLeast(0)
            val to = (m.range.last + 1 + CONTEXT).coerceAtMost(text.length)
            lastEnd = to
            snippets += (if (from > 0) "…" else "") + text.substring(from, to).replace(Regex("\\s+"), " ").trim() + (if (to < text.length) "…" else "")
        }
        return Result(count, snippets)
    }
}

/** What may be typed into: never a secret, never a payment field. Pure, unit-tested. */
object FieldSafety {
    private val OK_TYPES = setOf("", "text", "email", "tel", "url", "search", "number", "textarea")
    private val SECRET_WORDS = Regex(
        "pass(word|wd)?|has[lł]o|\\bpin\\b|cvv|cvc|card|karta|kart[aęy]|iban|account[ _-]?n|konto|pesel|\\botp\\b|one[ _-]?time|sms|token|secret|ssn|security[ _-]?code|kod (bezp|sms|weryf)",
        RegexOption.IGNORE_CASE,
    )

    fun fillable(field: FormField): Boolean {
        if (field.type.lowercase() !in OK_TYPES) return false
        val ac = field.autocomplete.lowercase()
        if (ac.startsWith("cc-") || "password" in ac || "one-time" in ac) return false
        return !SECRET_WORDS.containsMatchIn(field.label) && !SECRET_WORDS.containsMatchIn(field.signature)
    }
}

/** Reads the table of an `answer` action (`{"columns":[...],"rows":[[...]]}`) however sloppily the model wrote it. */
internal object AnswerTable {
    fun parse(element: JsonElement?): TableData? {
        val obj = element as? JsonObject ?: return null
        val columns = (obj["columns"] ?: obj["headers"] ?: obj["header"])?.let(::cells).orEmpty().take(AgentLimits.MAX_TABLE_COLUMNS)
        val rows = ((obj["rows"] ?: obj["data"]) as? JsonArray).orEmpty().mapNotNull { row ->
            when (row) {
                is JsonArray -> cells(row)
                // {"name":"x","price":"y"}: the values in key order; the keys become the columns when there are none.
                is JsonObject -> row.values.map { text(it) }
                else -> null
            }?.take(AgentLimits.MAX_TABLE_COLUMNS)
        }.filter { r -> r.any { it.isNotBlank() } }.take(AgentLimits.MAX_TABLE_ROWS)
        if (rows.isEmpty()) return null
        val firstObject = ((obj["rows"] ?: obj["data"]) as? JsonArray)?.firstOrNull() as? JsonObject
        val header = columns.ifEmpty { firstObject?.keys?.take(AgentLimits.MAX_TABLE_COLUMNS)?.toList().orEmpty() }
        return TableData(header, rows)
    }

    private fun cells(element: JsonElement): List<String> = (element as? JsonArray)?.map { text(it) } ?: listOf(text(element))

    private fun text(e: JsonElement): String = when (e) {
        is JsonNull -> ""
        is JsonPrimitive -> e.contentOrNull.orEmpty().replace(Regex("\\s+"), " ").trim().take(160)
        else -> e.toString().take(160)
    }
}

/** Searching the user's own bookmarks, history and notes for the agent: all words must occur, accents and case ignored. */
object LocalSearch {
    private val SPACES = Regex("\\s+")

    fun words(query: String): List<String> =
        com.voluene.monobrowser.ui.palette.PaletteEngine.fold(query).split(SPACES).filter { it.length >= 2 }.take(6)

    fun matches(haystack: String, words: List<String>): Boolean {
        if (words.isEmpty()) return false
        val folded = com.voluene.monobrowser.ui.palette.PaletteEngine.fold(haystack)
        return words.all { it in folded }
    }

    /** A short piece of [text] around the first word of [words] that occurs in it ("" when none). */
    fun snippet(text: String, words: List<String>, context: Int = 80): String {
        if (text.isBlank()) return ""
        val folded = com.voluene.monobrowser.ui.palette.PaletteEngine.fold(text)
        // Folding can change the length (ß -> ss): only trust the position when it did not.
        val at = if (folded.length == text.length) words.map { folded.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0 else 0
        val from = (at - context).coerceAtLeast(0)
        val to = (at + context).coerceAtMost(text.length)
        return (if (from > 0) "…" else "") + text.substring(from, to).replace(SPACES, " ").trim() + (if (to < text.length) "…" else "")
    }
}

package com.voluene.monobrowser.elementpicker

/** One element of the picked element's ancestor chain, as the page script describes it ([PickerMessages.parseSelection]). */
data class NodeInfo(
    val tag: String,
    val id: String?,
    val classes: List<String>,
    /** Whitelisted attributes ([ElementSelector.STABLE_ATTRS]) with their values. */
    val attrs: Map<String, String>,
    /** 1-based position among the siblings with the same tag (`:nth-of-type`). */
    val nth: Int,
    /** How many siblings (itself included) have the same tag. */
    val sameTag: Int,
)

/**
 * Turns an element (a [NodeInfo] chain, `chain[0]` = the element, then its parents up to just below `<body>`) into CSS
 * selectors, best (most stable, shortest) first. The page script then keeps the first one that matches exactly that
 * element. Pure and unit-tested; everything the page sends is checked here ([isSafeSelector] is the last gate before a
 * rule reaches the filter engine), so a hostile page cannot smuggle other filters (scriptlets, network rules) into the file.
 */
object ElementSelector {
    /** Attributes that usually identify a component rather than its looks. */
    val STABLE_ATTRS = listOf(
        "data-testid", "data-test-id", "data-test", "data-qa", "data-cy", "data-component", "data-role", "data-ad-slot",
        "aria-label", "role", "name", "itemprop",
    )
    const val MAX_CHAIN = 12
    const val MAX_SELECTOR = 300
    const val MAX_CANDIDATES = 30
    private const val MAX_ATTR_VALUE = 80

    private val TAG = Regex("^[a-z][a-z0-9-]{0,30}$")
    private val ATTR_VALUE = Regex("^[\\p{L}\\p{N} _.\\-/]{1,$MAX_ATTR_VALUE}$")
    private val PLAIN_IDENT = Regex("^-?[A-Za-z_][A-Za-z0-9_-]*$")
    /** Prefixes of generated names (CSS-in-JS, framework counters): `css-1abc`, `sc-bdVaJa`, `_ngcontent-xyz`. */
    private val GENERATED_PREFIX = Regex("^(css|sc|jsx|svelte|emotion|ember|yui|_ngcontent|_nghost|ng)[-_]")
    private val HEX = Regex("^[0-9a-f]{8,}$")
    private val CAMEL_WORDS = Regex("^[A-Za-z][a-z]{2,}([A-Z][a-z]{2,})+$")

    /**
     * True for a class / id that looks generated (CSS-in-JS and CSS-module hashes, framework counters, UUIDs): it will not
     * survive the next build or page load, so a selector must not rely on it.
     */
    fun looksRandom(token: String): Boolean {
        if (token.isEmpty()) return true
        if (token.length > 60) return true
        if (token.any { !it.isLetterOrDigit() && it != '-' && it != '_' }) return true // `:r1:`, `a:b` (Tailwind variants) ...
        if (GENERATED_PREFIX.containsMatchIn(token)) return true
        if (token.length >= 8 && HEX.matches(token.replace("-", "").replace("_", ""))) return true
        for (segment in token.split('-', '_')) {
            if (segment.isEmpty()) continue
            val digits = segment.count { it.isDigit() }
            val letters = segment.count { it.isLetter() }
            if (digits == segment.length && segment.length >= 4) return true // 12345
            if (segment.length >= 5 && digits >= 2 && letters >= 1) return true // a1b2c3, ember123, x7Kq92
            if (segment.length in 5..12 && segment.count { it.isUpperCase() } >= 2 && !CAMEL_WORDS.matches(segment) &&
                segment.none { it.isDigit() } && !segment.all { it.isUpperCase() }
            ) return true // bdVaJa
        }
        return false
    }

    private fun stableId(n: NodeInfo): String? = n.id?.takeIf { it.isNotEmpty() && !looksRandom(it) }

    private fun stableClasses(n: NodeInfo): List<String> =
        n.classes.filter { it.isNotEmpty() && PLAIN_IDENT.matches(it) && !looksRandom(it) }.distinct().take(6)

    private fun stableAttrs(n: NodeInfo): List<Pair<String, String>> = STABLE_ATTRS.mapNotNull { name ->
        val value = n.attrs[name]?.takeIf { ATTR_VALUE.matches(it) } ?: return@mapNotNull null
        // Labels and roles are words; the other attributes are identifiers that may be generated.
        val words = name == "role" || name == "aria-label"
        if (!words && looksRandom(value.replace(' ', '-').replace('/', '-').replace('.', '-'))) null else name to value
    }

    private fun tagOf(n: NodeInfo): String? = n.tag.lowercase().takeIf { TAG.matches(it) }

    /** True when the node alone says something stable about the element: an id, a stable attribute, or a stable class. */
    private fun strong(n: NodeInfo): Boolean = stableId(n) != null || stableAttrs(n).isNotEmpty() || stableClasses(n).isNotEmpty()

    /** Selectors for the node alone, best first (without the tag when the tag adds nothing). */
    private fun simple(n: NodeInfo): List<String> {
        val tag = tagOf(n) ?: return emptyList()
        val out = LinkedHashSet<String>()
        stableId(n)?.let { out += "#${escapeIdent(it) ?: return@let}" }
        val attrs = stableAttrs(n)
        for ((name, value) in attrs) out += "$tag[$name=${quote(value)}]"
        val classes = stableClasses(n)
        for (c in classes) escapeIdent(c)?.let { out += "$tag.$it" }
        if (classes.size >= 2) {
            val escaped = classes.mapNotNull(::escapeIdent)
            if (escaped.size >= 2) out += tag + escaped.take(2).joinToString("") { ".$it" }
            if (escaped.size >= 3) out += tag + escaped.take(3).joinToString("") { ".$it" }
        }
        return out.toList()
    }

    /** `tag` plus, when the siblings share it, `:nth-of-type(n)`: one step of a structural path. */
    private fun step(n: NodeInfo): String? {
        val tag = tagOf(n) ?: return null
        return if (n.sameTag > 1 && n.nth >= 1) "$tag:nth-of-type(${n.nth})" else tag
    }

    /** The best single-node selector of an ancestor used as an anchor (id, then attribute, then class). */
    private fun anchor(n: NodeInfo): String? = simple(n).firstOrNull()

    /**
     * Candidate selectors for `chain[level]`, best first: stable single-node selectors, the same anchored under a stable
     * ancestor (descendant, then child path), and in the end the full structural path from `<body>` (always unique).
     */
    fun candidates(chain: List<NodeInfo>, level: Int): List<String> {
        if (level !in chain.indices) return emptyList()
        val out = LinkedHashSet<String>()
        fun add(s: String?) {
            if (s != null && out.size < MAX_CANDIDATES && isSafeSelector(s)) out += s
        }
        val node = chain[level]
        simple(node).forEach(::add)
        // Anchored under a stable ancestor: `anchor node`, and the strict child path.
        for (j in level + 1 until minOf(chain.size, level + 5)) {
            val a = chain[j]
            if (!strong(a)) continue
            val anchorSel = anchor(a) ?: continue
            val path = (j - 1 downTo level).map { step(chain[it]) }
            if (path.any { it == null }) continue
            val nodeSimple = simple(node).firstOrNull()
            if (nodeSimple != null) add("$anchorSel $nodeSimple")
            add("$anchorSel > " + path.joinToString(" > "))
            if (j > level + 1) add("$anchorSel " + path.joinToString(" > "))
        }
        // Structural path from the top: unique by construction.
        val full = (chain.size - 1 downTo level).map { step(chain[it]) }
        if (full.none { it == null }) add("body > " + full.joinToString(" > "))
        // Without a tag we cannot build a thing for this node; fall back to nothing.
        return out.toList()
    }

    /** `tag.firstClass` / `tag#id`, shown on the highlight and in the bar. */
    fun label(n: NodeInfo): String {
        val tag = tagOf(n) ?: n.tag.take(20)
        val id = stableId(n)
        if (id != null) return "$tag#${id.take(30)}"
        val cls = stableClasses(n).firstOrNull() ?: n.classes.firstOrNull { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } }
        return if (cls != null) "$tag.${cls.take(30)}" else tag
    }

    /** `"value"` for an attribute selector: `\` and `"` escaped. */
    fun quote(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /**
     * A CSS identifier ([CSS.escape]): characters outside `[A-Za-z0-9_-]` (and non-ASCII) are backslash-escaped, a leading
     * digit becomes `\3X `. Null for control characters or an empty string (the token is not used then).
     */
    fun escapeIdent(s: String): String? {
        if (s.isEmpty() || s.any { it.code < 0x20 || it.code == 0x7f }) return null
        val sb = StringBuilder()
        s.forEachIndexed { i, c ->
            when {
                c.code >= 0x80 || c == '_' || c == '-' || c in 'a'..'z' || c in 'A'..'Z' -> {
                    if (c == '-' && s.length == 1) sb.append("\\-") else sb.append(c)
                }
                c in '0'..'9' -> if (i == 0 || (i == 1 && s[0] == '-')) sb.append("\\3").append(c).append(' ') else sb.append(c)
                else -> sb.append('\\').append(c)
            }
        }
        return sb.toString()
    }

    private val QUOTED = Regex("\"(?:[^\"\\\\]|\\\\.)*\"")
    private val ESCAPE = Regex("\\\\(?:[0-9a-fA-F]{1,6} ?|.)")
    private val NTH = Regex(":nth-of-type\\(\\d{1,3}\\)")
    private val FORBIDDEN_INSIDE = Regex("[{};<@!$%^&|`',()\\u0000-\\u001f\\u007f]")

    /**
     * The last gate before a selector becomes a `host##selector` rule: only what [candidates] can produce (tags, `#id`,
     * `.class`, `[attr="value"]`, `:nth-of-type(n)`, descendant / child combinators). Nothing that starts another kind of
     * filter (`+js(...)`, procedural `:has-text(...)`, a second rule on a new line, a comment...).
     */
    fun isSafeSelector(selector: String): Boolean {
        if (selector.isBlank() || selector.length > MAX_SELECTOR || selector != selector.trim()) return false
        if (!selector[0].let { it.isLetter() || it == '#' || it == '.' || it == '[' }) return false
        if (selector.contains("##") || selector.contains("#@#") || selector.contains("#?#") || selector.contains("#$#")) return false
        // Quoted attribute values may hold anything printable except what is forbidden below; look at the rest without them.
        val values = QUOTED.findAll(selector).map { it.value }.toList()
        if (values.any { FORBIDDEN_INSIDE.containsMatchIn(it.replace(ESCAPE, "")) }) return false
        val skeleton = selector.replace(QUOTED, "\"\"").replace(ESCAPE, "x").replace(NTH, "")
        if (skeleton.contains(':')) return false
        if (FORBIDDEN_INSIDE.containsMatchIn(skeleton) || skeleton.replace("\"\"", "").contains('"')) return false
        // Balanced brackets, no comment.
        if (selector.contains("/*") || selector.contains("*/")) return false
        var depth = 0
        for (c in skeleton) {
            if (c == '[') depth++
            if (c == ']') depth--
            if (depth < 0 || depth > 1) return false
        }
        return depth == 0
    }
}

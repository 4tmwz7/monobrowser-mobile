package com.voluene.monobrowser.ui.palette

/** Pure logic of the palette's keyboard navigation (arrows, Ctrl+Enter, Alt+Enter). */
object PaletteKeys {
    /** Moves the highlight by [delta] rows and wraps around; 0 when there is nothing to highlight. */
    fun move(selected: Int, delta: Int, count: Int): Int {
        if (count <= 0) return 0
        return ((selected.coerceIn(0, count - 1) + delta) % count + count) % count
    }

    /**
     * Index of the highlighted row: the row that equals [picked] (the user's choice survives the list being rebuilt
     * while history / suggestions arrive), otherwise the first one.
     */
    fun indexOf(results: List<PaletteResult>, picked: PaletteResult?): Int {
        if (picked == null) return 0
        return results.indexOf(picked).takeIf { it >= 0 } ?: 0
    }

    /** One bare word: letters / digits / hyphens, at least one letter, no dot, space, scheme or path. */
    private val BARE_WORD = Regex("^[\\p{L}\\p{N}][\\p{L}\\p{N}-]*$")

    /**
     * Ctrl+Enter, the way Chrome does it: `example` becomes `https://www.example.com`. Null when the text is not a
     * bare word (then the key acts like a plain Enter).
     */
    fun bareWordUrl(input: String): String? {
        val word = input.trim()
        if (!BARE_WORD.matches(word) || word.none { it.isLetter() }) return null
        return "https://www.${word.lowercase()}.com"
    }
}

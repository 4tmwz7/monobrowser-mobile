package com.voluene.monobrowser.notes

/**
 * In-memory undo/redo of the notes editor, as a list of snapshots. Typing is grouped: consecutive keystrokes (one
 * character at a time, less than [groupMs] apart, not crossing a word boundary) become one undo step; anything else
 * (toolbar actions, paste, deleting a selection, smart Enter) is a step of its own.
 */
class EditHistory(
    initial: TextState,
    private val clock: () -> Long = System::currentTimeMillis,
    private val groupMs: Long = 1_000,
    private val maxEntries: Int = 200,
    /** Total characters kept over all snapshots (a long note must not cost 200 copies of itself). */
    private val maxChars: Int = 2_000_000,
) {
    private val states = ArrayList<TextState>().apply { add(initial) }
    private var index = 0
    private var lastTime = 0L
    private var lastWasTyping = false
    private var boundaryNext = false

    val canUndo: Boolean get() = index > 0
    val canRedo: Boolean get() = index < states.lastIndex
    val current: TextState get() = states[index]

    /** Records [next] (the editor's new text and selection). [typing] marks a plain keystroke. No-op when the text is unchanged. */
    fun record(next: TextState, typing: Boolean) {
        val now = clock()
        val cur = states[index]
        if (next.text == cur.text) {
            // Only the selection moved: it belongs to the current snapshot and ends the typing group.
            states[index] = next
            lastWasTyping = false
            return
        }
        while (states.lastIndex > index) states.removeAt(states.lastIndex) // a new edit drops the redo branch
        val merge = typing && lastWasTyping && !boundaryNext && now - lastTime <= groupMs && index > 0
        if (merge) {
            states[index] = next
        } else {
            states.add(next)
            index++
        }
        lastWasTyping = typing
        lastTime = now
        boundaryNext = typing && endsWord(cur.text, next.text)
        trim()
    }

    /** The state to go back to, or null. */
    fun undo(): TextState? {
        if (!canUndo) return null
        index--
        lastWasTyping = false
        return states[index]
    }

    fun redo(): TextState? {
        if (!canRedo) return null
        index++
        lastWasTyping = false
        return states[index]
    }

    /** Typing a space or line break (or deleting one) closes the group, so Undo goes word by word. */
    private fun endsWord(before: String, after: String): Boolean {
        val changed = if (after.length >= before.length) {
            val i = commonPrefix(before, after)
            after.getOrNull(i)
        } else {
            before.getOrNull(commonPrefix(before, after))
        }
        return changed != null && changed.isWhitespace()
    }

    private fun commonPrefix(a: String, b: String): Int {
        val n = minOf(a.length, b.length)
        var i = 0
        while (i < n && a[i] == b[i]) i++
        return i
    }

    private fun trim() {
        var total = states.sumOf { it.text.length }
        while (states.size > 1 && index > 0 && (states.size > maxEntries || total > maxChars)) {
            total -= states.removeAt(0).text.length
            index--
        }
    }

    companion object {
        /**
         * True when [after] is [before] with exactly one character inserted or deleted (a keystroke), not a paste, cut,
         * selection replacement or programmatic change.
         */
        fun isKeystroke(before: String, after: String): Boolean {
            if (kotlin.math.abs(after.length - before.length) != 1) return false
            val shorter = if (after.length < before.length) after else before
            val longer = if (after.length < before.length) before else after
            val p = (0 until shorter.length).firstOrNull { shorter[it] != longer[it] } ?: shorter.length
            return shorter.regionMatches(p, longer, p + 1, shorter.length - p)
        }
    }
}

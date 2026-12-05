package com.voluene.monobrowser.browser

import android.view.KeyEvent

/** What a hardware-keyboard shortcut does (DeX, tablets with a keyboard cover, Bluetooth keyboards). */
enum class ShortcutKind {
    NEW_TAB, NEW_PRIVATE_TAB, CLOSE_TAB, REOPEN_CLOSED,
    FOCUS_ADDRESS, NEXT_TAB, PREVIOUS_TAB, SELECT_TAB, LAST_TAB,
    RELOAD, BACK, FORWARD, ESCAPE,
    FIND, FIND_NEXT, FIND_PREVIOUS, BOOKMARK,
    ZOOM_IN, ZOOM_OUT, ZOOM_RESET,
    HISTORY, DOWNLOADS, BOOKMARKS,
    PRINT, HOME,
    /** Split view of two tabs (wide windows): Ctrl+\ starts / ends it, Ctrl+Shift+\ and F6 move the focus between the panes. */
    TOGGLE_SPLIT, SWITCH_PANE,
    /** F6: the other pane while a split is shown, else the address (like FOCUS_ADDRESS). */
    FOCUS_PANE_OR_ADDRESS,
}

/** A matched shortcut; [index] is the 0-based tab for [ShortcutKind.SELECT_TAB]. */
data class Shortcut(val kind: ShortcutKind, val index: Int = 0)

/**
 * The browser's keyboard map (desktop Chrome / Firefox conventions). Pure: key code + modifiers in, action out.
 *
 * Only Ctrl / Alt combinations and a few function keys are taken; plain keys always reach the page (Chromium
 * needs them for typing, scrolling and the page's own shortcuts), and so do the standard editing combinations
 * (Ctrl+A/C/V/X/Z/Y, Ctrl+arrows, Ctrl+Backspace). Meta (the Windows / Search key) is left to the system, which
 * uses it for its own shortcuts on DeX and Android 14+.
 */
object KeyShortcuts {
    /**
     * Ctrl+Shift+\ / F6 move the focus to the other pane of a shown split: nothing but the address palette (or no overlay at
     * all) may be open; the palette, which a tap on a bar's address field opens, is closed by the switch.
     */
    fun switchesPane(splitActive: Boolean, overlayNoneOrPalette: Boolean, somethingElseOpen: Boolean): Boolean =
        splitActive && overlayNoneOrPalette && !somethingElseOpen

    /** Shortcuts that may auto-repeat while the key is held (cycling tabs, zooming). */
    fun repeats(kind: ShortcutKind): Boolean = kind == ShortcutKind.NEXT_TAB || kind == ShortcutKind.PREVIOUS_TAB ||
        kind == ShortcutKind.ZOOM_IN || kind == ShortcutKind.ZOOM_OUT || kind == ShortcutKind.FIND_NEXT || kind == ShortcutKind.FIND_PREVIOUS

    /** Shortcuts that act on the page itself: they do nothing while a full-screen screen (settings, history, ...) covers it. */
    fun actsOnPage(kind: ShortcutKind): Boolean = when (kind) {
        ShortcutKind.RELOAD, ShortcutKind.BOOKMARK, ShortcutKind.ZOOM_IN, ShortcutKind.ZOOM_OUT, ShortcutKind.ZOOM_RESET,
        ShortcutKind.FIND_NEXT, ShortcutKind.FIND_PREVIOUS, ShortcutKind.PRINT, ShortcutKind.HOME -> true
        else -> false
    }

    /** Reader text size (px) after a Ctrl+= / Ctrl+- / Ctrl+0 step while the reader is open: steps of 2 within [range]. */
    fun readerFontStep(current: Int, kind: ShortcutKind, range: IntRange, default: Int): Int = when (kind) {
        ShortcutKind.ZOOM_IN -> (current + 2).coerceIn(range)
        ShortcutKind.ZOOM_OUT -> (current - 2).coerceIn(range)
        ShortcutKind.ZOOM_RESET -> default
        else -> current
    }

    /**
     * [alt] is the LEFT Alt only: right Alt is AltGr on Polish and many other layouts (ą, ę, ł, ...), which must
     * always type into the page. [altAny] is either Alt: some keyboards / remote bridges report AltGr the Windows way,
     * as Ctrl + right Alt, so Ctrl with any Alt is never a shortcut, and neither is anything with right Alt alone.
     */
    fun match(keyCode: Int, ctrl: Boolean, shift: Boolean, alt: Boolean, meta: Boolean = false, altAny: Boolean = alt): Shortcut? {
        if (meta) return null
        fun of(kind: ShortcutKind, index: Int = 0) = Shortcut(kind, index)
        if (ctrl && !alt && !altAny) {
            return when (keyCode) {
                KeyEvent.KEYCODE_T -> of(if (shift) ShortcutKind.REOPEN_CLOSED else ShortcutKind.NEW_TAB)
                KeyEvent.KEYCODE_N -> if (shift) of(ShortcutKind.NEW_PRIVATE_TAB) else of(ShortcutKind.NEW_TAB)
                KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_F4 -> if (shift) null else of(ShortcutKind.CLOSE_TAB)
                KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_E -> if (shift) null else of(ShortcutKind.FOCUS_ADDRESS)
                KeyEvent.KEYCODE_TAB -> of(if (shift) ShortcutKind.PREVIOUS_TAB else ShortcutKind.NEXT_TAB)
                KeyEvent.KEYCODE_PAGE_DOWN -> if (shift) null else of(ShortcutKind.NEXT_TAB)
                KeyEvent.KEYCODE_PAGE_UP -> if (shift) null else of(ShortcutKind.PREVIOUS_TAB)
                in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_8 -> if (shift) null else of(ShortcutKind.SELECT_TAB, keyCode - KeyEvent.KEYCODE_1)
                KeyEvent.KEYCODE_9 -> if (shift) null else of(ShortcutKind.LAST_TAB)
                KeyEvent.KEYCODE_R -> of(ShortcutKind.RELOAD) // Ctrl+Shift+R: the same (no separate cache bypass)
                KeyEvent.KEYCODE_F -> if (shift) null else of(ShortcutKind.FIND)
                KeyEvent.KEYCODE_G -> of(if (shift) ShortcutKind.FIND_PREVIOUS else ShortcutKind.FIND_NEXT)
                KeyEvent.KEYCODE_D -> if (shift) null else of(ShortcutKind.BOOKMARK)
                KeyEvent.KEYCODE_P -> if (shift) null else of(ShortcutKind.PRINT)
                // Ctrl without any Alt (the AltGr guard above): where "\" is typed with AltGr, the key is the page's.
                KeyEvent.KEYCODE_BACKSLASH -> of(if (shift) ShortcutKind.SWITCH_PANE else ShortcutKind.TOGGLE_SPLIT)
                KeyEvent.KEYCODE_H -> if (shift) null else of(ShortcutKind.HISTORY)
                KeyEvent.KEYCODE_J -> if (shift) null else of(ShortcutKind.DOWNLOADS)
                KeyEvent.KEYCODE_B, KeyEvent.KEYCODE_O -> if (shift) of(ShortcutKind.BOOKMARKS) else null
                // Ctrl+= and Ctrl+Shift+= (the "+" on most layouts), the numeric keypad, and a dedicated plus key.
                KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_NUMPAD_ADD -> of(ShortcutKind.ZOOM_IN)
                KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> if (shift) null else of(ShortcutKind.ZOOM_OUT)
                KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> if (shift) null else of(ShortcutKind.ZOOM_RESET)
                else -> null
            }
        }
        if (alt && !ctrl) {
            return when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (shift) null else of(ShortcutKind.BACK)
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (shift) null else of(ShortcutKind.FORWARD)
                KeyEvent.KEYCODE_D -> if (shift) null else of(ShortcutKind.FOCUS_ADDRESS)
                KeyEvent.KEYCODE_MOVE_HOME -> if (shift) null else of(ShortcutKind.HOME)
                else -> null
            }
        }
        // Ctrl+Alt (either Alt) and right Alt: AltGr on many layouts (Polish ą, ę, ...) - always the page's.
        if (ctrl || alt || altAny) return null
        return when (keyCode) {
            KeyEvent.KEYCODE_F5 -> of(ShortcutKind.RELOAD)
            KeyEvent.KEYCODE_F6 -> if (shift) null else of(ShortcutKind.FOCUS_PANE_OR_ADDRESS)
            KeyEvent.KEYCODE_F3 -> of(if (shift) ShortcutKind.FIND_PREVIOUS else ShortcutKind.FIND_NEXT)
            // Escape only acts when something can be closed or stopped; otherwise the page gets it (see the handler).
            KeyEvent.KEYCODE_ESCAPE -> if (shift) null else of(ShortcutKind.ESCAPE)
            // The "forward" side button of a mouse (its "back" button is the system Back, handled as usual).
            KeyEvent.KEYCODE_FORWARD -> of(ShortcutKind.FORWARD)
            KeyEvent.KEYCODE_REFRESH -> of(ShortcutKind.RELOAD)
            else -> null
        }
    }
}

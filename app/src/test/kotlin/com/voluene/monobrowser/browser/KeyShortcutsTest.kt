package com.voluene.monobrowser.browser

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyShortcutsTest {
    private fun ctrl(key: Int, shift: Boolean = false) = KeyShortcuts.match(key, ctrl = true, shift = shift, alt = false)?.kind
    private fun alt(key: Int) = KeyShortcuts.match(key, ctrl = false, shift = false, alt = true)?.kind
    private fun plain(key: Int, shift: Boolean = false) = KeyShortcuts.match(key, ctrl = false, shift = shift, alt = false)?.kind

    @Test fun tabs() {
        assertEquals(ShortcutKind.NEW_TAB, ctrl(KeyEvent.KEYCODE_T))
        assertEquals(ShortcutKind.REOPEN_CLOSED, ctrl(KeyEvent.KEYCODE_T, shift = true))
        assertEquals(ShortcutKind.NEW_PRIVATE_TAB, ctrl(KeyEvent.KEYCODE_N, shift = true))
        assertEquals(ShortcutKind.CLOSE_TAB, ctrl(KeyEvent.KEYCODE_W))
        assertEquals(ShortcutKind.CLOSE_TAB, ctrl(KeyEvent.KEYCODE_F4))
        assertEquals(ShortcutKind.NEXT_TAB, ctrl(KeyEvent.KEYCODE_TAB))
        assertEquals(ShortcutKind.PREVIOUS_TAB, ctrl(KeyEvent.KEYCODE_TAB, shift = true))
        assertEquals(ShortcutKind.NEXT_TAB, ctrl(KeyEvent.KEYCODE_PAGE_DOWN))
        assertEquals(ShortcutKind.PREVIOUS_TAB, ctrl(KeyEvent.KEYCODE_PAGE_UP))
    }

    @Test fun numberedTabs() {
        assertEquals(Shortcut(ShortcutKind.SELECT_TAB, 0), KeyShortcuts.match(KeyEvent.KEYCODE_1, true, false, false))
        assertEquals(Shortcut(ShortcutKind.SELECT_TAB, 7), KeyShortcuts.match(KeyEvent.KEYCODE_8, true, false, false))
        assertEquals(ShortcutKind.LAST_TAB, ctrl(KeyEvent.KEYCODE_9))
        assertNull(plain(KeyEvent.KEYCODE_1)) // typing digits
    }

    @Test fun addressBarAndNavigation() {
        assertEquals(ShortcutKind.FOCUS_ADDRESS, ctrl(KeyEvent.KEYCODE_L))
        assertEquals(ShortcutKind.FOCUS_ADDRESS, ctrl(KeyEvent.KEYCODE_K))
        assertEquals(ShortcutKind.FOCUS_ADDRESS, alt(KeyEvent.KEYCODE_D))
        assertEquals(ShortcutKind.FOCUS_ADDRESS, plain(KeyEvent.KEYCODE_F6))
        assertEquals(ShortcutKind.RELOAD, ctrl(KeyEvent.KEYCODE_R))
        assertEquals(ShortcutKind.RELOAD, ctrl(KeyEvent.KEYCODE_R, shift = true))
        assertEquals(ShortcutKind.RELOAD, plain(KeyEvent.KEYCODE_F5))
        assertEquals(ShortcutKind.BACK, alt(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(ShortcutKind.FORWARD, alt(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(ShortcutKind.FORWARD, plain(KeyEvent.KEYCODE_FORWARD)) // mouse side button
        assertEquals(ShortcutKind.ESCAPE, plain(KeyEvent.KEYCODE_ESCAPE))
    }

    @Test fun pageActions() {
        assertEquals(ShortcutKind.FIND, ctrl(KeyEvent.KEYCODE_F))
        assertEquals(ShortcutKind.FIND_NEXT, ctrl(KeyEvent.KEYCODE_G))
        assertEquals(ShortcutKind.FIND_PREVIOUS, ctrl(KeyEvent.KEYCODE_G, shift = true))
        assertEquals(ShortcutKind.FIND_NEXT, plain(KeyEvent.KEYCODE_F3))
        assertEquals(ShortcutKind.FIND_PREVIOUS, plain(KeyEvent.KEYCODE_F3, shift = true))
        assertEquals(ShortcutKind.BOOKMARK, ctrl(KeyEvent.KEYCODE_D))
        assertEquals(ShortcutKind.ZOOM_IN, ctrl(KeyEvent.KEYCODE_EQUALS))
        assertEquals(ShortcutKind.ZOOM_IN, ctrl(KeyEvent.KEYCODE_EQUALS, shift = true)) // "+" on US / PL layouts
        assertEquals(ShortcutKind.ZOOM_IN, ctrl(KeyEvent.KEYCODE_NUMPAD_ADD))
        assertEquals(ShortcutKind.ZOOM_OUT, ctrl(KeyEvent.KEYCODE_MINUS))
        assertEquals(ShortcutKind.ZOOM_RESET, ctrl(KeyEvent.KEYCODE_0))
        assertEquals(ShortcutKind.HISTORY, ctrl(KeyEvent.KEYCODE_H))
        assertEquals(ShortcutKind.DOWNLOADS, ctrl(KeyEvent.KEYCODE_J))
        assertEquals(ShortcutKind.BOOKMARKS, ctrl(KeyEvent.KEYCODE_B, shift = true))
        assertEquals(ShortcutKind.BOOKMARKS, ctrl(KeyEvent.KEYCODE_O, shift = true))
    }

    @Test fun editingKeysStayWithThePage() {
        // Standard text editing: copy, paste, cut, select all, undo, redo, bold in page editors, word jumps.
        for (key in listOf(
            KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_Z,
            KeyEvent.KEYCODE_Y, KeyEvent.KEYCODE_B, KeyEvent.KEYCODE_I, KeyEvent.KEYCODE_U, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_ENTER,
        )) {
            assertNull("ctrl $key", ctrl(key))
        }
        // Plain typing and navigation keys.
        for (key in listOf(KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_ENTER)) {
            assertNull("plain $key", plain(key))
        }
        // Alt+arrows with shift (selection in some editors) and Alt alone on letters.
        assertNull(KeyShortcuts.match(KeyEvent.KEYCODE_DPAD_LEFT, ctrl = false, shift = true, alt = true))
        assertNull(alt(KeyEvent.KEYCODE_A))
    }

    @Test fun altGrAndMetaAreNeverShortcuts() {
        // Ctrl+Alt (AltGr on Polish layouts: ą ę ś ł ...).
        assertNull(KeyShortcuts.match(KeyEvent.KEYCODE_A, ctrl = true, shift = false, alt = true))
        assertNull(KeyShortcuts.match(KeyEvent.KEYCODE_L, ctrl = true, shift = false, alt = true))
        // Meta / Search key: the system's.
        assertNull(KeyShortcuts.match(KeyEvent.KEYCODE_T, ctrl = true, shift = false, alt = false, meta = true))
        assertNull(KeyShortcuts.match(KeyEvent.KEYCODE_D, ctrl = false, shift = false, alt = false, meta = true))
    }

    @Test fun ctrlWithRightAltIsAltGr() {
        // Windows-style AltGr = Ctrl + right Alt: left Alt is not set, but the key still types (ł, ę, ń).
        assertNull(KeyShortcuts.match(KeyEvent.KEYCODE_L, ctrl = true, shift = false, alt = false, altAny = true))
        assertNull(KeyShortcuts.match(KeyEvent.KEYCODE_E, ctrl = true, shift = false, alt = false, altAny = true))
        assertNull(KeyShortcuts.match(KeyEvent.KEYCODE_N, ctrl = true, shift = false, alt = false, altAny = true))
        assertNull(KeyShortcuts.match(KeyEvent.KEYCODE_T, ctrl = true, shift = true, alt = false, altAny = true))
        // Right Alt alone with a function key / arrows is not a shortcut either.
        assertNull(KeyShortcuts.match(KeyEvent.KEYCODE_F5, ctrl = false, shift = false, alt = false, altAny = true))
        assertNull(KeyShortcuts.match(KeyEvent.KEYCODE_ESCAPE, ctrl = false, shift = false, alt = false, altAny = true))
        assertNull(KeyShortcuts.match(KeyEvent.KEYCODE_DPAD_LEFT, ctrl = false, shift = false, alt = false, altAny = true))
        // Left Alt (altAny follows it) keeps its shortcuts.
        assertEquals(ShortcutKind.BACK, KeyShortcuts.match(KeyEvent.KEYCODE_DPAD_LEFT, ctrl = false, shift = false, alt = true, altAny = true)?.kind)
        // Plain Ctrl is unaffected.
        assertEquals(ShortcutKind.FOCUS_ADDRESS, KeyShortcuts.match(KeyEvent.KEYCODE_L, ctrl = true, shift = false, alt = false, altAny = false)?.kind)
    }

    @Test fun onlyCyclingAndZoomRepeat() {
        assertTrue(KeyShortcuts.repeats(ShortcutKind.NEXT_TAB))
        assertTrue(KeyShortcuts.repeats(ShortcutKind.ZOOM_IN))
        assertFalse(KeyShortcuts.repeats(ShortcutKind.CLOSE_TAB))
        assertFalse(KeyShortcuts.repeats(ShortcutKind.NEW_TAB))
    }
}

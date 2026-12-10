package com.voluene.monobrowser.browser

import android.graphics.Rect
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View

/**
 * Extra entries of the text selection menu of a page (the floating toolbar over selected text): [MonoWebView] wraps the
 * callback the WebView starts its action mode with, so the system's own entries (copy, share, select all, ...) stay and
 * ours are added to the same menu. [items] is asked each time the menu is built (labels follow the app language, and an
 * empty list adds nothing), [onShown] when a selection menu has appeared.
 */
internal class SelectionMenu(
    private val items: () -> List<Item>,
    private val onShown: () -> Unit = {},
) {
    /** [run] receives [finish], which closes the action mode once the async action (e.g. reading JS selection) has completed. */
    class Item(
        val id: Int,
        val label: String,
        val order: Int,
        val showAsAction: Int = MenuItem.SHOW_AS_ACTION_IF_ROOM,
        val run: (finish: () -> Unit) -> Unit,
    )

    fun wrap(inner: ActionMode.Callback): ActionMode.Callback = Wrapped(inner)

    private inner class Wrapped(private val inner: ActionMode.Callback) : ActionMode.Callback2() {
        private var current: List<Item> = emptyList()

        private fun addOurs(menu: Menu): Boolean {
            var added = false
            for (item in current) {
                if (menu.findItem(item.id) != null) continue
                menu.add(Menu.NONE, item.id, item.order, item.label).setShowAsAction(item.showAsAction)
                added = true
            }
            return added
        }

        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            val created = inner.onCreateActionMode(mode, menu)
            if (created) {
                current = runCatching(items).getOrDefault(emptyList())
                addOurs(menu)
                if (current.isNotEmpty()) runCatching(onShown)
            }
            return created
        }

        // The system may rebuild its menu on a changed selection: ours is put back when it is gone.
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            val changed = inner.onPrepareActionMode(mode, menu)
            if (current.isEmpty()) current = runCatching(items).getOrDefault(emptyList())
            val added = addOurs(menu)
            if (added) runCatching { mode.invalidateContentRect() }
            return added || changed
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            val ours = current.firstOrNull { it.id == item.itemId } ?: return inner.onActionItemClicked(mode, item)
            val finish = { runCatching { mode.finish() }; Unit }
            runCatching { ours.run(finish) }.onFailure { finish() }
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            current = emptyList()
            inner.onDestroyActionMode(mode)
        }

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            val callback2 = inner as? ActionMode.Callback2
            if (callback2 != null) callback2.onGetContentRect(mode, view, outRect) else super.onGetContentRect(mode, view, outRect)
        }
    }

    companion object {
        const val ID_HIGHLIGHT = 0x4d480001
        const val ID_HIGHLIGHT_NOTE = 0x4d480002
    }
}

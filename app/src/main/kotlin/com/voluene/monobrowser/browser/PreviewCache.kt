package com.voluene.monobrowser.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.voluene.monobrowser.util.UrlUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Small page previews for the tab grid ([thumbnails]) and sharper ones for the page swipe ([previews]): copies of the
 * page as it is on screen (GPU copy, nothing redrawn on the main thread). The small ones of normal tabs are also kept on
 * disk ([ThumbnailStore]) and come back after a restart; the sharper ones are memory only. Sizes follow the device's memory
 * budget ([MemoryBudget]); nothing is copied from an HDR window ([HdrPolicy]).
 */
internal class PreviewCache(
    private val core: TabCore,
    private val memoryConstrained: Boolean,
    lane: CoroutineScope,
) {
    private val disk = ThumbnailStore(ThumbnailStore.directory(core.app), lane, MAX_THUMBNAILS)
    /** The in-memory thumbnails were dropped (short of memory): the next overlay that shows them reloads from disk. */
    private var dropped = false
    /** When a private tab was last left (elapsedRealtime), see [ThumbnailFiles.mayPersist]. */
    private var privateLeftAt = Long.MIN_VALUE / 2
    private var activePrivate = false

    /** The window is in HDR colour mode (set by the Activity, main thread); see [HdrPolicy]. */
    var hdrWindow = false
        set(value) {
            if (field && !value) hdrOffAt = SystemClock.elapsedRealtime()
            field = value
        }
    private var hdrOffAt = Long.MIN_VALUE / 2

    /** Small page previews for the tab grid (newest [MAX_THUMBNAILS] tabs). */
    private val _thumbnails = MutableStateFlow<Map<Long, ImageBitmap>>(emptyMap())
    val thumbnails: StateFlow<Map<Long, ImageBitmap>> = _thumbnails.asStateFlow()

    /** Sharper previews for the page swipe (memory only, newest [MAX_PAGE_PREVIEWS] recently active tabs). */
    private val previewLru = LinkedHashMap<Long, ImageBitmap>()
    private val _previews = MutableStateFlow<Map<Long, ImageBitmap>>(emptyMap())
    val previews: StateFlow<Map<Long, ImageBitmap>> = _previews.asStateFlow()

    /**
     * Tab whose previews the running bar swipe keeps alive (the neighbour sliding in); null when no swipe runs.
     * Set by the UI while the swipe's page layer shows the neighbour: a capture of the departing page inserts
     * into the preview maps and must not evict the preview being drawn. Main thread only.
     */
    var protectedPreviewId: Long? = null

    /**
     * Copies the tab's page as it is on screen (GPU copy, nothing redrawn on the main thread) and then runs [then]
     * (always, also when there was nothing to copy). Only a page that is actually visible can be copied; while a
     * full-screen overlay covers it, the copy is skipped. One GPU copy serves both previews: the sharper one for
     * the page swipe, and the tab grid's small one scaled down from it.
     */
    fun capture(id: Long, privateFloating: Boolean = false, then: () -> Unit = {}) {
        val webView = core.webViews[id]
        val tab = core.tabs.value.firstOrNull { it.id == id }
        val activityHost = core.host
        // Never from an HDR window (or right after it left HDR): the copy would be washed out (HdrPolicy).
        if (HdrPolicy.skipScreenCopy(hdrWindow, SystemClock.elapsedRealtime(), hdrOffAt)) return then()
        if (webView == null || tab == null || activityHost == null || overlayOpen || !webView.isShown ||
            webView.width <= 0 || webView.height <= 0 || !UrlUtils.isHttpUrl(tab.url)
        ) return then()
        // Several triggers fire for one gesture (bar touch, then the switch): a preview this fresh is reused.
        val now = SystemClock.elapsedRealtime()
        if (now - (capturedAt[id] ?: Long.MIN_VALUE / 2) < CAPTURE_FRESH_MS && _previews.value.containsKey(id)) return then()
        // The sharper preview drives the size (the swipe draws it at the page's size); the grid copy is scaled down.
        val width = previewWidth
        val height = (webView.height * width.toFloat() / webView.width).toInt().coerceIn(1, width * 2)
        // The top part of the page (the bitmap is shorter than the view when the view is very tall).
        val visibleHeight = (height * webView.width.toFloat() / width).toInt().coerceAtMost(webView.height)
        // RGB_565 straight from the GPU copy (half the memory, no second full-size bitmap); ARGB only where the
        // device's PixelCopy refused 565 once.
        val config = if (pixelCopy565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        val runtime = Runtime.getRuntime()
        val bytes = width.toLong() * height * (if (config == Bitmap.Config.RGB_565) 2 else 4)
        if (!MemoryBudget.canCapture(runtime.maxMemory(), runtime.totalMemory() - runtime.freeMemory(), bytes)) return then()
        val bitmap = runCatching { Bitmap.createBitmap(width, height, config) }.getOrNull() ?: return then()
        val location = IntArray(2).also(webView::getLocationInWindow)
        val source = android.graphics.Rect(location[0], location[1], location[0] + webView.width, location[1] + visibleHeight)
        // Decided now, for what is on screen now (the copy arrives later).
        val persist = ThumbnailFiles.mayPersist(
            tabPrivate = tab.isPrivate,
            privateFloating = privateFloating,
            privateGlance = core.glance.value?.isPrivate == true,
            privateNeighbour = protectedPreviewId?.let(core::isPrivate) == true,
            sincePrivateLeftMs = now - privateLeftAt,
        )
        val generation = disk.generation
        activityHost.copyFromScreen(source, bitmap) { ok ->
            then()
            if (!ok) {
                if (config == Bitmap.Config.RGB_565) pixelCopy565 = false
                bitmap.recycle()
                return@copyFromScreen
            }
            capturedAt[id] = now
            core.scope.launch {
                val sharp = if (bitmap.config == Bitmap.Config.RGB_565) bitmap else withContext(Dispatchers.Default) {
                    runCatching { bitmap.copy(Bitmap.Config.RGB_565, false).also { bitmap.recycle() } }.getOrDefault(bitmap)
                }
                val small = withContext(Dispatchers.Default) { runCatching { gridPreview(sharp) }.getOrDefault(sharp) }
                if (storeThumbnail(id, small) && persist) disk.save(id, small, generation)
                storePreview(id, sharp)
            }
        }
    }

    /** The tab grid's small preview, scaled down from a sharper capture (same geometry the old copies had). */
    private fun gridPreview(sharp: Bitmap): Bitmap {
        val width = THUMBNAIL_WIDTH
        val height = (sharp.height * width.toFloat() / sharp.width).toInt().coerceIn(1, (THUMBNAIL_WIDTH * 1.6f).toInt())
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        Canvas(out).drawBitmap(
            sharp,
            android.graphics.Rect(0, 0, sharp.width, (height.toFloat() / width * sharp.width).toInt().coerceAtMost(sharp.height)),
            android.graphics.RectF(0f, 0f, width.toFloat(), height.toFloat()),
            null,
        )
        return out
    }

    /** Width of the sharper swipe preview: about half the screen, drawn at the page's width in the gesture. */
    private val previewWidth: Int
        get() = MemoryBudget.previewWidth(core.app.resources.displayMetrics.widthPixels, memoryConstrained)

    /** When each tab's preview was last copied (elapsedRealtime), for [CAPTURE_FRESH_MS]. */
    private val capturedAt = HashMap<Long, Long>()
    /** PixelCopy into RGB_565 works on this device (it is tried first; one refusal switches to ARGB_8888). */
    private var pixelCopy565 = true

    /** Set by the UI: a full-screen overlay covers the page, so it cannot be copied from the screen. */
    @Volatile var overlayOpen: Boolean = false
        set(value) {
            field = value
            if (value && dropped) restore(core.tabs.value.filterNot { it.isPrivate }.map { it.id }.toSet())
        }

    /**
     * Loads the thumbnails of the tabs in [ids] from disk, off the main thread, and drops every other file (tabs that are
     * gone). A newer capture already in memory stays.
     */
    fun restore(ids: Set<Long>) {
        dropped = false
        val runtime = Runtime.getRuntime()
        disk.load(
            keep = ids,
            room = { MemoryBudget.canCapture(runtime.maxMemory(), runtime.totalMemory() - runtime.freeMemory(), it) },
        ) { loaded, generation ->
            if (generation != disk.generation) return@load
            val open = core.tabs.value.filterNot { it.isPrivate }.map { it.id }.toSet()
            _thumbnails.update { current ->
                val next = LinkedHashMap<Long, ImageBitmap>()
                loaded.forEach { (id, bitmap) -> if (id in open && id !in current) next[id] = bitmap.asImageBitmap() }
                next.putAll(current)
                while (next.size > MAX_THUMBNAILS) next.remove(next.keys.first())
                next
            }
        }
    }

    /** Writes thumbnails still waiting (the app may be killed in the background). */
    fun flush() = disk.flush()

    /** "Clear data": no thumbnail stays on disk (the ones in memory go with the process or their tab). */
    fun deleteSaved() {
        dropped = false
        disk.clear()
    }

    private fun storeThumbnail(id: Long, bitmap: Bitmap): Boolean {
        if (core.tabs.value.none { it.id == id }) return false
        _thumbnails.update { old ->
            // Re-inserting moves the tab to the end: the oldest previews are dropped first (never the swipe's neighbour).
            val next = LinkedHashMap(old)
            next.remove(id)
            next[id] = bitmap.asImageBitmap()
            while (next.size > MAX_THUMBNAILS) {
                val eldest = next.keys.firstOrNull { it != protectedPreviewId } ?: break
                next.remove(eldest)
            }
            next
        }
        return true
    }

    /** Like [storeThumbnail] for the sharper swipe previews (hard limit [MAX_PAGE_PREVIEWS]). */
    private fun storePreview(id: Long, bitmap: Bitmap) {
        if (core.tabs.value.none { it.id == id }) return
        previewLru.remove(id)
        previewLru[id] = bitmap.asImageBitmap()
        while (previewLru.size > MAX_PAGE_PREVIEWS) {
            val eldest = previewLru.keys.firstOrNull { it != protectedPreviewId } ?: break
            previewLru.remove(eldest)
        }
        _previews.value = LinkedHashMap(previewLru)
    }

    /**
     * Keeps a tab's sharper preview among the newest: the swipe previews follow the recently active tabs.
     * Mutates [previewLru] directly (MutableStateFlow compares maps by AbstractMap.equals, which ignores order).
     */
    fun touch(id: Long) {
        val private = core.isPrivate(id)
        if (activePrivate && !private) privateLeftAt = SystemClock.elapsedRealtime()
        activePrivate = private
        val value = previewLru.remove(id) ?: return
        previewLru[id] = value
    }

    /**
     * A closed tab's previews go (and its copy-throttle entry), the saved file too: "Undo" and "Reopen closed tab" open a
     * new tab (new id) without a preview.
     */
    fun remove(id: Long) {
        disk.delete(id)
        _thumbnails.update { it - id }
        if (previewLru.remove(id) != null) _previews.value = LinkedHashMap(previewLru)
        capturedAt.remove(id)
    }

    /** The last private tab closed: no preview of a tab that is gone stays among the swipe previews. */
    fun keepPreviewsOf(ids: Set<Long>) {
        if (previewLru.keys.retainAll(ids)) _previews.value = LinkedHashMap(previewLru)
    }

    /** Memory is short (a mild trim): the sharper previews go. */
    fun dropPreviews() {
        previewLru.clear()
        _previews.value = emptyMap()
        capturedAt.clear()
    }

    /** Memory is short: every preview in memory goes (the saved thumbnails are read again when needed). */
    fun clear() {
        dropped = true
        capturedAt.clear()
        _thumbnails.value = emptyMap()
        previewLru.clear()
        _previews.value = emptyMap()
    }

    private companion object {
        /** A page preview younger than this is reused instead of copied again. */
        const val CAPTURE_FRESH_MS = 500L
        const val THUMBNAIL_WIDTH = 300
        const val MAX_THUMBNAILS = 30
        /** Hard limit of the sharper page-swipe previews (memory only). */
        const val MAX_PAGE_PREVIEWS = 3
    }
}

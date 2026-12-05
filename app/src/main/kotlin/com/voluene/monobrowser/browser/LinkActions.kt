package com.voluene.monobrowser.browser

import com.voluene.monobrowser.settings.LinkLongPress
import com.voluene.monobrowser.util.UrlUtils

/** What a long-press on a link does. */
enum class LongPressOutcome { GLANCE, MENU, NONE }

/** Entries of the link context menu. */
enum class LinkMenuAction {
    OPEN_TAB, OPEN_BACKGROUND, OPEN_SPLIT, OPEN_PRIVATE, GLANCE, COPY, SHARE,
    // Image (long-press / right click on a picture; an image link has both groups)
    SAVE_IMAGE, OPEN_IMAGE_TAB, OPEN_IMAGE_BACKGROUND, SHARE_IMAGE, COPY_IMAGE,
}

/** Pure decisions for link long-presses (unit-tested; the [TabManager] and the UI only execute them). */
object LinkActions {
    /** Links the previews / new tabs can handle. Everything else (mailto:, tel:, ...) can only be copied or shared. */
    fun isWebLink(url: String?): Boolean = url != null && UrlUtils.isHttpUrl(url.trim())

    /** Long-press: the configured action for web links; non-web links always get the menu; blank links do nothing. */
    fun onLongPress(url: String?, setting: LinkLongPress): LongPressOutcome = when {
        url.isNullOrBlank() -> LongPressOutcome.NONE
        !isWebLink(url) -> LongPressOutcome.MENU
        setting == LinkLongPress.GLANCE -> LongPressOutcome.GLANCE
        else -> LongPressOutcome.MENU
    }

    /**
     * Menu entries in display order. A private source tab only opens private tabs (links never leave the private
     * profile), so "open in private tab" is redundant there. [OPEN_SPLIT] is listed always; the screen leaves it out
     * when the window is too small for a split view.
     */
    fun menu(url: String, sourceIsPrivate: Boolean): List<LinkMenuAction> =
        if (!isWebLink(url)) {
            listOf(LinkMenuAction.COPY, LinkMenuAction.SHARE)
        } else {
            buildList {
                add(LinkMenuAction.OPEN_TAB)
                add(LinkMenuAction.OPEN_BACKGROUND)
                add(LinkMenuAction.OPEN_SPLIT)
                if (!sourceIsPrivate) add(LinkMenuAction.OPEN_PRIVATE)
                add(LinkMenuAction.GLANCE)
                add(LinkMenuAction.COPY)
                add(LinkMenuAction.SHARE)
            }
        }

    /** Image sources the browser can save: web addresses, inline `data:` images and the page's own `blob:` objects. */
    fun isSavableImage(src: String?): Boolean {
        val s = src?.trim() ?: return false
        return UrlUtils.isHttpUrl(s) || s.startsWith("data:image/", ignoreCase = true) || s.startsWith("blob:", ignoreCase = true)
    }

    /**
     * Menu of a long-pressed picture. [linkUrl] is the link around it (null for a plain image): its link actions come
     * first, then the image's. Only a web image can be opened, shared or copied; `data:` / `blob:` ones can only be saved.
     */
    fun imageMenu(linkUrl: String?, imageUrl: String, sourceIsPrivate: Boolean): List<LinkMenuAction> = buildList {
        if (!linkUrl.isNullOrBlank()) addAll(menu(linkUrl, sourceIsPrivate))
        if (isSavableImage(imageUrl)) add(LinkMenuAction.SAVE_IMAGE)
        if (isWebLink(imageUrl)) {
            add(LinkMenuAction.OPEN_IMAGE_TAB)
            add(LinkMenuAction.OPEN_IMAGE_BACKGROUND)
            add(LinkMenuAction.SHARE_IMAGE)
            add(LinkMenuAction.COPY_IMAGE)
        }
    }

    /**
     * [src] when a long-pressed picture has something to offer (a web image, or a `data:image/` / `blob:` one that can
     * be saved); null for `content:`, `file:`, `javascript:` and other sources, whose menu would be empty.
     */
    fun usableImage(src: String?): String? {
        val s = src?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return s.takeIf { isSavableImage(it) || isWebLink(it) }
    }

    /** What a long-press on an image link does: the combined menu (link + image), whatever the link setting says. */
    fun onImageLongPress(linkUrl: String?, imageUrl: String?): LongPressOutcome = when {
        imageUrl.isNullOrBlank() || (!isSavableImage(imageUrl) && !isWebLink(imageUrl)) ->
            if (linkUrl.isNullOrBlank()) LongPressOutcome.NONE else LongPressOutcome.MENU
        else -> LongPressOutcome.MENU
    }

    /** Whether a tab opened from [sourceIsPrivate] with an explicit private request is private. */
    fun opensPrivate(sourceIsPrivate: Boolean, explicitPrivate: Boolean) = sourceIsPrivate || explicitPrivate
}

/**
 * The link / image context menu that is currently shown. [url] is the link ("" for a picture that is not a link),
 * [imageUrl] the picture's source (null for a plain link).
 */
data class LinkMenuState(
    val url: String, val sourceTabId: Long, val sourceIsPrivate: Boolean, val imageUrl: String? = null,
    /** A mouse right click: where the pointer was (window pixels), so wide windows can open the menu there. */
    val at: Pair<Int, Int>? = null,
) {
    val actions: List<LinkMenuAction>
        get() = if (imageUrl != null) LinkActions.imageMenu(url.ifBlank { null }, imageUrl, sourceIsPrivate) else LinkActions.menu(url, sourceIsPrivate)

    /** Menu header: the link, else the picture's address (a long `data:` URL is cut). */
    val header: String get() = url.ifBlank { imageUrl.orEmpty() }.let { if (it.length > 200) it.take(200) + "…" else it }
}

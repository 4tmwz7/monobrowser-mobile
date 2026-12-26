package com.voluene.monobrowser.settings

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Size of a main menu tile: SMALL = the icon only (half height), NORMAL = icon and label, WIDE = two cells wide. */
@Serializable(with = MenuTileSizeSerializer::class)
enum class MenuTileSize { SMALL, NORMAL, WIDE }

/** Reads an unknown size (a newer app's) as NORMAL instead of failing the whole settings file (map values are not coerced by the JSON reader). */
object MenuTileSizeSerializer : KSerializer<MenuTileSize> {
    override val descriptor = PrimitiveSerialDescriptor("MenuTileSize", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: MenuTileSize) = encoder.encodeString(value.name)
    override fun deserialize(decoder: Decoder): MenuTileSize =
        decoder.decodeString().let { name -> MenuTileSize.entries.firstOrNull { it.name == name } ?: MenuTileSize.NORMAL }
}

/**
 * Entries of the main menu (the grid behind the address bar's menu button). The enum name is the stable id stored
 * in the settings. The declaration order is only the historical order (see [MenuLayout.LEGACY_ORDER]); the default
 * order is [MenuLayout.DEFAULT_ORDER]. Add a new entry at the end here AND at its place in DEFAULT_ORDER: an id that is
 * missing from a stored order is appended automatically.
 */
enum class MenuId {
    NEW_TAB, NEW_PRIVATE_TAB, BOOKMARKS, BOOKMARK_TOGGLE, HISTORY, PICTURE_IN_PICTURE, SETTINGS, SHARE,
    FIND, DOWNLOADS, READER, REOPEN_CLOSED, NOTES, NOTE_ADD, DESKTOP_SITE, PAGE_THEME,
    /** Reads any page aloud (the article when reader view finds one, otherwise the page's visible text). */
    READ_ALOUD,
    /** On-device AI: a summary of the page (only where the phone supports it and the setting is on). */
    AI_SUMMARIZE,
    /** Two tabs side by side: starts the split view / closes it (wide windows only). */
    SPLIT_VIEW,
    /** Swaps the two panes (only while a split view is shown). */
    SWAP_PANES,
    /** "Highlights on this page": the list of the page's highlights (select text -> Highlight to make one). */
    HIGHLIGHTS,
    /** Devices: send this tab to a paired device, continue from one, share the workspace live (see handoff/). */
    DEVICES,
    /** Leaves the app (and runs "Clear data on exit" when it is on). */
    EXIT,
    /**
     * Element picker: tap an element of the page to hide it for good (saved as a cosmetic rule `host##selector` in the
     * personal ad-block rules). The menu skips an entry that has no action, so this one only shows once the picker exists.
     */
    REMOVE_ELEMENT,
    /** Keeps the page for offline use: a web archive on its reading list entry. */
    SAVE_OFFLINE,
    /** Hides the address bar for a while (it covers something on the page); a handle at the edge brings it back. */
    HIDE_BAR,
    /** An icon of the page on the phone's home screen. */
    ADD_TO_HOME;

    /** Settings cannot be hidden (it is the way back to this configuration). */
    val mandatory: Boolean get() = this == SETTINGS
}

/**
 * Order and visibility of the main menu: a stored order of ids plus a set of hidden ids (not "the visible list"),
 * so entries added by a later version appear at the end instead of vanishing. Pure, unit-tested.
 */
object MenuLayout {
    /**
     * The default order (4 columns). The first seven visible tiles are shown before "More" (two rows):
     * row 1 the always-available hubs, row 2 the most used page actions. New tab / private tab are folded: the bar's
     * swipe-up and the tab sidebar already open them. Settings stays among the first seven (code pins it anyway);
     * the 7th slot is "Hide bar" (a page's own bar or banner covering something is common enough to be one tap away), and
     * while a video plays the video tile (PICTURE_IN_PICTURE) takes it. Share folds behind "More".
     */
    val DEFAULT_ORDER: List<MenuId> = listOf(
        MenuId.BOOKMARKS, MenuId.HISTORY, MenuId.DOWNLOADS, MenuId.SETTINGS,
        MenuId.BOOKMARK_TOGGLE, MenuId.FIND, MenuId.PICTURE_IN_PICTURE, MenuId.HIDE_BAR, MenuId.SHARE,
        MenuId.NEW_TAB, MenuId.NEW_PRIVATE_TAB, MenuId.REOPEN_CLOSED, MenuId.READER, MenuId.SAVE_OFFLINE, MenuId.ADD_TO_HOME,
        MenuId.READ_ALOUD, MenuId.AI_SUMMARIZE, MenuId.PAGE_THEME, MenuId.DESKTOP_SITE,
        MenuId.NOTES, MenuId.NOTE_ADD, MenuId.HIGHLIGHTS, MenuId.DEVICES,
        MenuId.SPLIT_VIEW, MenuId.SWAP_PANES, MenuId.REMOVE_ELEMENT, MenuId.EXIT,
    )

    /** The default order of versions before 0.4.5 (the enum's declaration order). */
    val LEGACY_ORDER: List<MenuId> = MenuId.entries.toList()

    /**
     * True when [stored] is just the old default written out (an editor that saved without moving anything, or a
     * stored order of an older version that lacks later entries): such a user never chose an order, so the new
     * default applies. Any real reordering keeps the stored order.
     */
    fun isLegacyDefault(stored: List<String>): Boolean {
        val known = parseIds(stored).distinct()
        return known.isNotEmpty() && known + LEGACY_ORDER.filter { it !in known } == LEGACY_ORDER
    }

    private fun parseIds(ids: List<String>): List<MenuId> =
        ids.mapNotNull { id -> MenuId.entries.firstOrNull { it.name == id } }

    /** Every known entry exactly once: the stored [order] (unknown ids and duplicates dropped), then the rest in default order. */
    fun order(stored: List<String>): List<MenuId> {
        val known = parseIds(stored).distinct()
        return known + DEFAULT_ORDER.filter { it !in known }
    }

    fun hidden(stored: List<String>): Set<MenuId> = parseIds(stored).filterNot { it.mandatory }.toSet()

    /** Entries to show, in order (context-dependent ones are filtered by the caller, which knows the page / tab). */
    fun visible(storedOrder: List<String>, storedHidden: List<String>): List<MenuId> {
        val hidden = hidden(storedHidden)
        return order(storedOrder).filter { it !in hidden }
    }

    /** Settings-ready values: [order] as ids, hidden entries as ids (never the mandatory one). */
    fun ids(order: List<MenuId>): List<String> = order.map { it.name }

    /** Canonical form of the stored fields; empty (= default) stays empty. */
    fun sanitizeOrder(stored: List<String>): List<String> =
        if (stored.isEmpty() || isLegacyDefault(stored)) emptyList() else ids(order(stored))

    fun sanitizeHidden(stored: List<String>): List<String> = MenuId.entries.filter { it in hidden(stored) }.map { it.name }

    fun toggle(hidden: List<String>, id: MenuId): List<String> {
        if (id.mandatory) return sanitizeHidden(hidden)
        val set = hidden(hidden)
        return MenuId.entries.filter { if (it == id) it !in set else it in set }.map { it.name }
    }

    /** Moves [id] by [delta] places within the full order. */
    fun move(storedOrder: List<String>, id: MenuId, delta: Int): List<String> {
        val list = order(storedOrder).toMutableList()
        val index = list.indexOf(id)
        val target = (index + delta).coerceIn(0, list.lastIndex)
        if (index < 0 || target == index) return ids(list)
        list.add(target, list.removeAt(index))
        return ids(list)
    }

    /** Size of [id] in the stored map (keys are [MenuId] names); a tile without an entry is NORMAL. */
    fun size(stored: Map<String, MenuTileSize>, id: MenuId): MenuTileSize = stored[id.name] ?: MenuTileSize.NORMAL

    /** Canonical form of the stored sizes: known ids only, NORMAL (= no entry) dropped, in menu order. */
    fun sanitizeSizes(stored: Map<String, MenuTileSize>): Map<String, MenuTileSize> {
        val out = LinkedHashMap<String, MenuTileSize>()
        for (id in MenuId.entries) {
            val size = stored[id.name] ?: continue
            if (size != MenuTileSize.NORMAL) out[id.name] = size
        }
        return out
    }

    /** [stored] with the size of [id] set (NORMAL removes the entry). */
    fun withSize(stored: Map<String, MenuTileSize>, id: MenuId, size: MenuTileSize): Map<String, MenuTileSize> =
        sanitizeSizes(stored + (id.name to size))
}

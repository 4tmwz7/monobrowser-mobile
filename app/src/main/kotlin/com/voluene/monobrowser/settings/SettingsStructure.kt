package com.voluene.monobrowser.settings

/** The categories ("folders") of the Settings screen, in the order they are listed. */
enum class SettingsCategory { GENERAL, APPEARANCE, BAR_GESTURES, ADBLOCK, PRIVACY, PAGES, PERFORMANCE, AI, SYNC, DEVICES, ABOUT }

/** The headed groups of the category list. */
enum class SettingsGroup { BASIC, PROTECTION, BROWSING, MORE }

/** The headings inside a category page. */
enum class SettingsSection { SEARCH, STARTUP, TABS, NEW_TAB, BAR, GESTURES, FILTER_LISTS, WEBSITES, DATA, ISOLATION, DISPLAY, READER, LINKS, VIDEO, DATA_SAVING, SCRIPTS }

/**
 * Every row (or small, inseparable group of rows) of the Settings screen. The screen draws a category's rows by
 * listing its items here, and the search draws all of them: a setting lives in exactly one category.
 */
enum class SettingsItem {
    // General and search
    SEARCH_ENGINE, SEARCH_SUGGESTIONS, SEARCH_SHORTCUTS, STARTUP, LANGUAGE, DEFAULT_BROWSER,
    ARCHIVE_TABS,
    NEWTAB_PAGE, NEWTAB_FOCUS, TOP_SITES, START_BOOKMARKS, FAVICONS, START_BACKGROUND,

    // Appearance
    UI_STYLE,
    /** The colours: palettes of the default theme, and the way to the other themes. */
    PALETTE,
    MODE, ROUNDED_CORNERS, BLUR,

    // Bar and gestures
    TOOLBAR_POSITION, BAR_STYLE, TAB_BAR, TAB_SIDEBAR_STYLE, BAR_LAYOUT, MENU_LAYOUT, FULL_ADDRESS, ALWAYS_SHOW_BAR, GESTURES, GESTURE_TIPS,

    // Ad blocking
    ADBLOCK, EXCEPTIONS, RESET_STATS, ADBLOCK_CARD, ADBLOCK_WIFI_ONLY, ADBLOCK_CUSTOM,

    // Privacy and security
    HTTPS_ONLY, STRIP_TRACKING, GLOBAL_PRIVACY_CONTROL, PERMISSIONS, FINGERPRINT, FINGERPRINT_EXCEPTIONS, CLEAR_DATA, CLEAR_ON_EXIT,
    /** Password autofill and passkeys: opens the system's autofill settings. */
    PASSWORDS,
    /** A row that opens the private tabs sub-page. */
    PRIVATE_TABS,
    PRIVATE_LOCK, PRIVATE_SECURE, PRIVATE_CLEAR_SHARED,
    /** A row that opens the identity isolation sub-page. */
    IDENTITY,
    SITE_ISOLATION, IDENTITY_LINKS, IDENTITY_KEEP, IDENTITY_MAX, IDENTITY_CLEAR_ALL,

    // Pages
    PAGE_THEME, DARKEN_PAGES, SITE_THEMES, TEXT_SIZE, SITE_ZOOM, READER_FONT, READER_SERIF, LINK_LONG_PRESS, PIP, PIP_PAGE, HDR_VIDEO,
    DATA_SAVER, USERSCRIPTS,

    // Performance
    PAGE_COST, PAGE_COST_MEASURE, THROTTLE_BACKGROUND, PAGE_COST_RESET,

    // AI on this device
    AI_ENABLED, AI_STATUS, AI_LANGUAGE, AI_INFO,

    // Backup and sync
    BACKUP, SYNC_SETUP, SYNC_FILE, SYNC_NOW, SYNC_WHAT, SYNC_STOP,

    // Devices (handoff of tabs and live co-browsing with paired devices on the local network)
    DEVICES_ENABLE, DEVICES_NAME, DEVICES_PAIR, DEVICES_LIST,

    // About and updates
    ABOUT_APP, UPDATE_CARD, UPDATE_AUTO, CRASH_REPORT, LICENSES, ONBOARDING_AGAIN,
}

/** A run of rows of a category page under one heading (none when [section] is null). */
class SettingsBlock(val section: SettingsSection?, val items: List<SettingsItem>)

/** Which item belongs to which category, and in which order a category lists them. Pure data. */
object SettingsStructure {
    val groups: List<Pair<SettingsGroup, List<SettingsCategory>>> = listOf(
        SettingsGroup.BASIC to listOf(SettingsCategory.GENERAL, SettingsCategory.APPEARANCE, SettingsCategory.BAR_GESTURES),
        SettingsGroup.PROTECTION to listOf(SettingsCategory.ADBLOCK, SettingsCategory.PRIVACY),
        SettingsGroup.BROWSING to listOf(SettingsCategory.PAGES, SettingsCategory.PERFORMANCE),
        SettingsGroup.MORE to listOf(SettingsCategory.AI, SettingsCategory.SYNC, SettingsCategory.DEVICES, SettingsCategory.ABOUT),
    )

    /** Rows that open a page of their own, with the items drawn on that page. */
    private val subPages: Map<SettingsItem, List<SettingsItem>> = mapOf(
        SettingsItem.PRIVATE_TABS to listOf(SettingsItem.PRIVATE_LOCK, SettingsItem.PRIVATE_SECURE, SettingsItem.PRIVATE_CLEAR_SHARED),
        SettingsItem.IDENTITY to listOf(
            SettingsItem.SITE_ISOLATION, SettingsItem.IDENTITY_LINKS, SettingsItem.IDENTITY_KEEP, SettingsItem.IDENTITY_MAX,
            SettingsItem.IDENTITY_CLEAR_ALL,
        ),
    )

    private fun block(section: SettingsSection?, vararg items: SettingsItem) = SettingsBlock(section, items.toList())

    private val layout: Map<SettingsCategory, List<SettingsBlock>> = mapOf(
        SettingsCategory.GENERAL to listOf(
            block(SettingsSection.SEARCH, SettingsItem.SEARCH_ENGINE, SettingsItem.SEARCH_SUGGESTIONS, SettingsItem.SEARCH_SHORTCUTS),
            block(SettingsSection.STARTUP, SettingsItem.STARTUP, SettingsItem.LANGUAGE, SettingsItem.DEFAULT_BROWSER),
            block(SettingsSection.TABS, SettingsItem.ARCHIVE_TABS),
            block(
                SettingsSection.NEW_TAB, SettingsItem.NEWTAB_PAGE, SettingsItem.NEWTAB_FOCUS, SettingsItem.TOP_SITES,
                SettingsItem.START_BOOKMARKS, SettingsItem.FAVICONS, SettingsItem.START_BACKGROUND,
            ),
        ),
        SettingsCategory.APPEARANCE to listOf(
            block(null, SettingsItem.UI_STYLE, SettingsItem.PALETTE, SettingsItem.MODE, SettingsItem.ROUNDED_CORNERS, SettingsItem.BLUR),
        ),
        SettingsCategory.BAR_GESTURES to listOf(
            block(
                SettingsSection.BAR, SettingsItem.TOOLBAR_POSITION, SettingsItem.BAR_STYLE, SettingsItem.TAB_BAR, SettingsItem.TAB_SIDEBAR_STYLE, SettingsItem.BAR_LAYOUT,
                SettingsItem.MENU_LAYOUT, SettingsItem.FULL_ADDRESS, SettingsItem.ALWAYS_SHOW_BAR,
            ),
            block(SettingsSection.GESTURES, SettingsItem.GESTURES, SettingsItem.GESTURE_TIPS),
        ),
        SettingsCategory.ADBLOCK to listOf(
            block(null, SettingsItem.ADBLOCK, SettingsItem.EXCEPTIONS, SettingsItem.RESET_STATS),
            block(SettingsSection.FILTER_LISTS, SettingsItem.ADBLOCK_CARD, SettingsItem.ADBLOCK_WIFI_ONLY, SettingsItem.ADBLOCK_CUSTOM),
        ),
        SettingsCategory.PRIVACY to listOf(
            block(
                SettingsSection.WEBSITES, SettingsItem.HTTPS_ONLY, SettingsItem.STRIP_TRACKING,
                SettingsItem.GLOBAL_PRIVACY_CONTROL, SettingsItem.PERMISSIONS,
                SettingsItem.FINGERPRINT, SettingsItem.FINGERPRINT_EXCEPTIONS,
            ),
            block(SettingsSection.DATA, SettingsItem.PASSWORDS, SettingsItem.CLEAR_DATA, SettingsItem.CLEAR_ON_EXIT),
            block(SettingsSection.ISOLATION, SettingsItem.PRIVATE_TABS, SettingsItem.IDENTITY),
        ),
        SettingsCategory.PAGES to listOf(
            block(
                SettingsSection.DISPLAY, SettingsItem.PAGE_THEME, SettingsItem.DARKEN_PAGES, SettingsItem.SITE_THEMES,
                SettingsItem.TEXT_SIZE, SettingsItem.SITE_ZOOM,
            ),
            block(SettingsSection.READER, SettingsItem.READER_FONT, SettingsItem.READER_SERIF),
            block(SettingsSection.LINKS, SettingsItem.LINK_LONG_PRESS),
            block(SettingsSection.VIDEO, SettingsItem.PIP, SettingsItem.PIP_PAGE, SettingsItem.HDR_VIDEO),
            block(SettingsSection.DATA_SAVING, SettingsItem.DATA_SAVER),
            block(SettingsSection.SCRIPTS, SettingsItem.USERSCRIPTS),
        ),
        SettingsCategory.PERFORMANCE to listOf(
            block(null, SettingsItem.PAGE_COST, SettingsItem.PAGE_COST_MEASURE, SettingsItem.THROTTLE_BACKGROUND, SettingsItem.PAGE_COST_RESET),
        ),
        SettingsCategory.AI to listOf(
            block(null, SettingsItem.AI_ENABLED, SettingsItem.AI_STATUS, SettingsItem.AI_LANGUAGE, SettingsItem.AI_INFO),
        ),
        SettingsCategory.SYNC to listOf(
            block(
                null, SettingsItem.BACKUP, SettingsItem.SYNC_SETUP, SettingsItem.SYNC_FILE, SettingsItem.SYNC_NOW,
                SettingsItem.SYNC_WHAT, SettingsItem.SYNC_STOP,
            ),
        ),
        SettingsCategory.DEVICES to listOf(
            block(null, SettingsItem.DEVICES_ENABLE, SettingsItem.DEVICES_NAME, SettingsItem.DEVICES_PAIR, SettingsItem.DEVICES_LIST),
        ),
        SettingsCategory.ABOUT to listOf(
            block(
                null, SettingsItem.ABOUT_APP, SettingsItem.UPDATE_CARD, SettingsItem.UPDATE_AUTO, SettingsItem.CRASH_REPORT,
                SettingsItem.LICENSES, SettingsItem.ONBOARDING_AGAIN,
            ),
        ),
    )

    val categories: List<SettingsCategory> = groups.flatMap { it.second }

    /** What the page of [category] draws, in order. */
    fun blocks(category: SettingsCategory): List<SettingsBlock> = layout.getValue(category)

    /** The items drawn on the sub-page the row [item] opens; empty when it opens none. */
    fun subPageItems(item: SettingsItem): List<SettingsItem> = subPages[item].orEmpty()

    /** The row whose sub-page [item] is on; null for an item on a category page. */
    fun parentOf(item: SettingsItem): SettingsItem? = subPages.entries.firstOrNull { item in it.value }?.key

    /** Every item of [category] in display order, the items of a sub-page right after the row that opens it. */
    fun items(category: SettingsCategory): List<SettingsItem> =
        blocks(category).flatMap { it.items }.flatMap { listOf(it) + subPageItems(it) }

    /** The one category an [item] is in. */
    fun categoryOf(item: SettingsItem): SettingsCategory = categories.first { item in items(it) }
}

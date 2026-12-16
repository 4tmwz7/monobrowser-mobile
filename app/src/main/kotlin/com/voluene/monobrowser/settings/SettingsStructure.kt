package com.voluene.monobrowser.settings

/** The categories ("folders") of the Settings screen, in the order they are listed. */
enum class SettingsCategory { GENERAL, START_PAGE, APPEARANCE, TABS_GESTURES, PAGES, AI, PRIVACY, SYNC, DEVICES, ABOUT }

/**
 * Every row (or small, inseparable group of rows) of the Settings screen. The screen draws a category's rows by
 * listing its items here, and the search draws all of them: a setting lives in exactly one category.
 */
enum class SettingsItem {
    // General
    SEARCH_ENGINE, SEARCH_SUGGESTIONS, STARTUP, LANGUAGE, DEFAULT_BROWSER,

    // Start page
    NEWTAB_PAGE, TOP_SITES, START_BOOKMARKS, FAVICONS, START_BACKGROUND, NEWTAB_FOCUS,

    // Appearance
    UI_STYLE, THEME, MODE, PALETTE, ROUNDED_CORNERS, TOOLBAR_POSITION, BAR_STYLE, TAB_BAR, TAB_SIDEBAR_STYLE, BAR_LAYOUT, MENU_LAYOUT, FULL_ADDRESS, ALWAYS_SHOW_BAR,

    // Tabs and gestures
    LINK_LONG_PRESS, GESTURES, GESTURE_TIPS, PAGE_COST, PAGE_COST_MEASURE, THROTTLE_BACKGROUND,

    // Pages
    PAGE_THEME, DARKEN_PAGES, SITE_THEMES, TEXT_SIZE, SITE_ZOOM, PIP, PIP_PAGE, HDR_VIDEO, USERSCRIPTS,

    // AI on this device
    AI_ENABLED, AI_STATUS, AI_LANGUAGE, AI_INFO,

    // Privacy and blocking
    ADBLOCK, EXCEPTIONS, ADBLOCK_STATUS, ADBLOCK_LISTS, ADBLOCK_LAST_UPDATE, ADBLOCK_UPDATE_NOW, ADBLOCK_WIFI_ONLY,
    PERMISSIONS, STRIP_TRACKING, HTTPS_ONLY, CLEAR_DATA, RESET_STATS, CLEAR_ON_EXIT,
    PRIVATE_LOCK, PRIVATE_SECURE, PRIVATE_CLEAR_SHARED, ADBLOCK_CUSTOM, PAGE_COST_RESET,
    SITE_ISOLATION, IDENTITY_LINKS, IDENTITY_KEEP, IDENTITY_MAX, IDENTITY_CLEAR_ALL, FINGERPRINT, FINGERPRINT_EXCEPTIONS,

    // Sync
    BACKUP, SYNC_SETUP, SYNC_FILE, SYNC_NOW, SYNC_WHAT, SYNC_STOP,

    // Devices (handoff of tabs and live co-browsing with paired devices on the local network)
    DEVICES_ENABLE, DEVICES_NAME, DEVICES_PAIR, DEVICES_LIST,

    // About and updates
    ABOUT_APP, CRASH_REPORT, UPDATE_AUTO, UPDATE_CURRENT, UPDATE_LATEST, UPDATE_LAST_CHECK, UPDATE_CHECK_NOW, UPDATE_INSTALL, UPDATE_NOTES,
    LICENSES, WEBSITE,
}

/** Which item belongs to which category, and in which order a category lists them. Pure data. */
object SettingsStructure {
    private val layout: List<Pair<SettingsCategory, List<SettingsItem>>> = listOf(
        SettingsCategory.GENERAL to listOf(
            SettingsItem.SEARCH_ENGINE, SettingsItem.SEARCH_SUGGESTIONS, SettingsItem.STARTUP, SettingsItem.LANGUAGE,
            SettingsItem.DEFAULT_BROWSER,
        ),
        SettingsCategory.START_PAGE to listOf(
            SettingsItem.NEWTAB_PAGE, SettingsItem.TOP_SITES, SettingsItem.START_BOOKMARKS, SettingsItem.FAVICONS,
            SettingsItem.START_BACKGROUND, SettingsItem.NEWTAB_FOCUS,
        ),
        SettingsCategory.APPEARANCE to listOf(
            SettingsItem.UI_STYLE, SettingsItem.THEME, SettingsItem.MODE, SettingsItem.PALETTE, SettingsItem.ROUNDED_CORNERS, SettingsItem.TOOLBAR_POSITION, SettingsItem.BAR_STYLE, SettingsItem.TAB_BAR, SettingsItem.TAB_SIDEBAR_STYLE, SettingsItem.BAR_LAYOUT,
            SettingsItem.MENU_LAYOUT, SettingsItem.FULL_ADDRESS, SettingsItem.ALWAYS_SHOW_BAR,
        ),
        SettingsCategory.TABS_GESTURES to listOf(
            SettingsItem.LINK_LONG_PRESS, SettingsItem.GESTURES, SettingsItem.GESTURE_TIPS, SettingsItem.PAGE_COST, SettingsItem.PAGE_COST_MEASURE, SettingsItem.THROTTLE_BACKGROUND,
        ),
        SettingsCategory.PAGES to listOf(
            SettingsItem.PAGE_THEME, SettingsItem.DARKEN_PAGES, SettingsItem.SITE_THEMES, SettingsItem.TEXT_SIZE,
            SettingsItem.SITE_ZOOM, SettingsItem.PIP, SettingsItem.PIP_PAGE, SettingsItem.HDR_VIDEO, SettingsItem.USERSCRIPTS,
        ),
        SettingsCategory.AI to listOf(SettingsItem.AI_ENABLED, SettingsItem.AI_STATUS, SettingsItem.AI_LANGUAGE, SettingsItem.AI_INFO),
        SettingsCategory.PRIVACY to listOf(
            SettingsItem.ADBLOCK, SettingsItem.EXCEPTIONS, SettingsItem.PERMISSIONS, SettingsItem.STRIP_TRACKING,
            SettingsItem.HTTPS_ONLY, SettingsItem.CLEAR_DATA, SettingsItem.RESET_STATS, SettingsItem.PAGE_COST_RESET, SettingsItem.CLEAR_ON_EXIT,
            SettingsItem.PRIVATE_LOCK, SettingsItem.PRIVATE_SECURE, SettingsItem.PRIVATE_CLEAR_SHARED,
            SettingsItem.SITE_ISOLATION, SettingsItem.IDENTITY_LINKS, SettingsItem.IDENTITY_KEEP, SettingsItem.IDENTITY_MAX,
            SettingsItem.IDENTITY_CLEAR_ALL, SettingsItem.FINGERPRINT, SettingsItem.FINGERPRINT_EXCEPTIONS,
            SettingsItem.ADBLOCK_STATUS, SettingsItem.ADBLOCK_LISTS, SettingsItem.ADBLOCK_CUSTOM, SettingsItem.ADBLOCK_LAST_UPDATE,
            SettingsItem.ADBLOCK_UPDATE_NOW, SettingsItem.ADBLOCK_WIFI_ONLY,
        ),
        SettingsCategory.SYNC to listOf(
            SettingsItem.BACKUP, SettingsItem.SYNC_SETUP, SettingsItem.SYNC_FILE, SettingsItem.SYNC_NOW, SettingsItem.SYNC_WHAT, SettingsItem.SYNC_STOP,
        ),
        SettingsCategory.DEVICES to listOf(
            SettingsItem.DEVICES_ENABLE, SettingsItem.DEVICES_NAME, SettingsItem.DEVICES_PAIR, SettingsItem.DEVICES_LIST,
        ),
        SettingsCategory.ABOUT to listOf(
            SettingsItem.ABOUT_APP, SettingsItem.CRASH_REPORT, SettingsItem.UPDATE_AUTO, SettingsItem.UPDATE_CURRENT, SettingsItem.UPDATE_LATEST,
            SettingsItem.UPDATE_LAST_CHECK, SettingsItem.UPDATE_CHECK_NOW, SettingsItem.UPDATE_INSTALL, SettingsItem.UPDATE_NOTES,
            SettingsItem.LICENSES, SettingsItem.WEBSITE,
        ),
    )

    val categories: List<SettingsCategory> get() = layout.map { it.first }

    /** The items of [category] in display order. */
    fun items(category: SettingsCategory): List<SettingsItem> = layout.first { it.first == category }.second

    /** The one category an [item] is in. */
    fun categoryOf(item: SettingsItem): SettingsCategory = layout.first { item in it.second }.first
}

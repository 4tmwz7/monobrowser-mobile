package com.voluene.monobrowser.settings

import com.voluene.monobrowser.search.SearchShortcut
import com.voluene.monobrowser.search.SearchShortcuts
import com.voluene.monobrowser.util.UrlUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Search engines of the desktop app (`SearchEngine` in main.ts). */
@Serializable
enum class SearchEngine(val template: String?, val displayName: String) {
    GOOGLE("https://www.google.com/search?q={query}", "Google"),
    DUCKDUCKGO("https://duckduckgo.com/?q={query}", "DuckDuckGo"),
    BING("https://www.bing.com/search?q={query}", "Bing"),
    BRAVE("https://search.brave.com/search?q={query}", "Brave Search"),
    ECOSIA("https://www.ecosia.org/search?q={query}", "Ecosia"),
    STARTPAGE("https://www.startpage.com/do/search?q={query}", "Startpage"),
    CUSTOM(null, ""),
}

/** What the browser opens on launch (desktop `startupMode`: restore / newtab). */
@Serializable
enum class StartupMode { RESTORE, NEWTAB }

/** Content of a freshly opened tab. */
@Serializable
enum class NewTabPage { BLANK, HOMEPAGE }

@Serializable
enum class AppLanguage(val tag: String?) {
    SYSTEM(null), PL("pl"), EN("en");
}

/** Where the whole address bar lives; AUTO = top on wide landscape windows (see `WindowClass.startTwoPane`), bottom elsewhere. */
@Serializable
enum class ToolbarPosition { BOTTOM, TOP, AUTO }

/**
 * The tab bar of wide windows (at least 840 dp, see `TabStripLogic.MIN_WINDOW_WIDTH_DP`): none, a strip across the top of the
 * window (like desktop Chrome) or a list at the left edge. Phones and narrow windows never show it.
 */
@Serializable
enum class TabBarMode { OFF, TOP, SIDE }

/**
 * How the tab sidebar shows its tabs, each with a preview of its page: GRID = cards in two columns, LARGE = full-width
 * cards in one column, ROWS = rows with a small thumbnail at the left.
 */
@Serializable
enum class TabSidebarStyle { GRID, LARGE, ROWS }

/**
 * The look of the whole UI: MATERIAL = the familiar rounded Android look (soft shapes, springy motion, blur, shadows,
 * few dividers); MONO (shown as "Original") = the strictly monochrome, hard-edged look (its corners can still be
 * rounded, see [AppSettings.cornerRounding]).
 */
@Serializable
enum class UiStyle { MATERIAL, MONO }

/** How the address bar sits: a floating pill above the gesture line, docked full width, or AUTO = floating with gesture navigation, docked with buttons. */
@Serializable
enum class BarStyle { AUTO, FLOATING, DOCKED }

/** Light/dark choice; only the default theme follows it (colour presets are intrinsically light or dark). */
@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Default action of a long-press on a link in a page (desktop: Glance trigger; mobile has only the long-press). */
@Serializable
enum class LinkLongPress { GLANCE, MENU }

/** A site pinned to the start page. */
@Serializable
data class PinnedSite(val url: String, val title: String = "")

@Serializable
data class AppSettings(
    val version: Int = 1,
    val searchEngine: SearchEngine = SearchEngine.GOOGLE,
    val customSearchUrl: String = DEFAULT_CUSTOM_SEARCH_URL,
    val startupMode: StartupMode = StartupMode.RESTORE,
    val newTabPage: NewTabPage = NewTabPage.BLANK,
    val homepageUrl: String = "",
    val language: AppLanguage = AppLanguage.SYSTEM,
    val toolbarPosition: ToolbarPosition = ToolbarPosition.AUTO,
    val linkLongPress: LinkLongPress = LinkLongPress.GLANCE,
    /** Tab bar on wide windows: off / strip on top / list at the side. */
    val tabBar: TabBarMode = TabBarMode.TOP,
    /** The side list is folded to an icon rail (remembered). */
    val tabSideCollapsed: Boolean = false,
    /** Layout of the tab sidebar. Settings written before this existed read as GRID. */
    val tabSidebarStyle: TabSidebarStyle = TabSidebarStyle.GRID,
    /** "default", a preset id or "custom" (then [customTheme] is the user's own colours; see [CustomThemes]). */
    val themeId: String = Themes.DEFAULT_ID,
    /** The user's own theme colours (desktop format); kept when another theme is selected, so switching back loses nothing. */
    val customTheme: CustomTheme? = null,
    /** Legacy on/off "Rounded corners" (read from old settings only; [SettingsCodec.migrate] turns it into [cornerRounding]). */
    val roundedCorners: Boolean = false,
    /** How round the UI surfaces are in the MONO style, 0..100 % (0 = strictly rectangular; 50 = the old "Rounded corners"; see `MonoShapes`). */
    val cornerRounding: Int = 0,
    /** How strongly the MATERIAL style blurs the page behind sheets and menus, 0..100 % (0 = no blur, the veil alone). */
    val blurStrength: Int = DEFAULT_BLUR_STRENGTH,
    /** Look of the UI. Settings written before this existed read as MONO, so nobody's UI changes by an update. */
    val uiStyle: UiStyle = UiStyle.MONO,
    /** Floating pill or docked bar (AUTO follows the system navigation mode). */
    val barStyle: BarStyle = BarStyle.AUTO,
    /** Which ready-made set of bar gestures is in use; see [GestureBindings]. The three actions below are what counts. */
    val gesturePreset: GesturePreset = GesturePreset.NEW,
    /** Swipe on the address bar, left to right. */
    val gestureSwipeRight: GestureAction = GestureAction.TAB_SIDEBAR,
    /** Swipe on the address bar, right to left. */
    val gestureSwipeLeft: GestureAction = GestureAction.PREVIOUS_USED_TAB,
    /** Swipe up on the address bar (down when the bar is at the top). */
    val gestureSwipeUp: GestureAction = GestureAction.NEW_TAB,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Colours of the default theme. Settings written before this existed read as MONO, so nobody's colours change. */
    val appPalette: AppPalette = AppPalette.MONO,
    /** The user picked [appPalette] themselves: choosing a look no longer replaces it (see `OnboardingLogic.withLook`). */
    val appPaletteChosen: Boolean = false,
    /** Light/dark of web pages (`prefers-color-scheme`), independent of the browser UI [themeMode]; per-site overrides win. */
    val pageThemeMode: ThemeMode = ThemeMode.SYSTEM,
    /** When a page is dark, darken sites that have no dark theme of their own (WebView algorithmic darkening). */
    val darkenPages: Boolean = true,
    /** 0.2.0 setting (AUTO/FORCE/OFF, pages followed the app theme); read once by [SettingsCodec.decode], then dropped. */
    val webDarkMode: String? = null,
    val adblockEnabled: Boolean = true,
    val wifiOnlyListUpdates: Boolean = false,
    val onboardingDone: Boolean = false,
    /** Release builds: look for a new version on start and every 6 h (never downloads without a tap). */
    val autoUpdateCheck: Boolean = true,
    /** Page text size in percent (WebSettings.textZoom). */
    val textZoom: Int = 100,
    /** Start page (blank new tab): show the most visited sites. */
    val showTopSites: Boolean = true,
    /** Sites (host keys, see `TopSites.hostKey`) removed from the start page. */
    val hiddenTopSites: List<String> = emptyList(),
    /** A new blank tab opens the command palette with the keyboard right away (otherwise the start page shows). */
    val newTabFocusAddress: Boolean = false,
    /** Reader view text size in sp. */
    val readerFontSize: Int = DEFAULT_READER_FONT_SIZE,
    val readerSerif: Boolean = true,
    /** Ask the search engine for suggestions while typing (never in private tabs). */
    val searchSuggestions: Boolean = true,
    /** Address bar keywords ("w polska"); null = the built-in ones (see [SearchShortcuts]). */
    val searchShortcuts: List<SearchShortcut>? = null,
    /** The address bar stays on screen while scrolling (default: it hides on scroll down and returns on scroll up). */
    val alwaysShowBar: Boolean = false,
    /** Address bar: the whole URL instead of the site's host with a lock. */
    val showFullAddress: Boolean = false,
    /** Start page tiles the user pinned (shown before the most visited sites). */
    val pinnedSites: List<PinnedSite> = emptyList(),
    /** Remove utm_*, fbclid, gclid and similar trackers from links you open, copy and share. */
    val stripTracking: Boolean = true,
    /** Leaving the app while a video plays in the current tab shrinks it into a floating window (picture in picture). */
    val autoPictureInPicture: Boolean = true,
    /** The picture-in-picture window shows the whole page made small (with the site's own player controls); off = only the video. */
    val pipWholePage: Boolean = false,
    /** Full-screen videos switch the window to HDR on displays that support it (the browser UI itself stays SDR). */
    val hdrVideo: Boolean = true,
    /** Start page: show the bookmarks and bookmark folders the user chose (see `BookmarkData.startPage`). */
    val showStartBookmarks: Boolean = true,
    /** Elements of the address bar's row in order (names of [BarItem]); see [BarLayout]. A missing field = the default layout. */
    val barItems: List<String> = BarLayout.DEFAULT_IDS,
    /** The user put the tab counter on the bar themselves: it stays also where a swipe opens the tabs (see [BarLayout.shown]). */
    val tabsButtonChosen: Boolean = false,
    /** Main menu: order of the entries (names of [MenuId]); empty = default, ids missing here are appended. See [MenuLayout]. */
    val menuOrder: List<String> = emptyList(),
    /** Main menu entries the user hid (names of [MenuId]); Settings can never be hidden. */
    val menuHidden: List<String> = emptyList(),
    /** Main menu: tile size per entry (key = [MenuId] name); a missing entry is NORMAL. See [MenuLayout.size]. */
    val menuTileSizes: Map<String, MenuTileSize> = emptyMap(),
    /** Start page tiles show the site's icon (from the pages you visit; nothing is downloaded for it) instead of a letter. */
    val showFavicons: Boolean = true,
    /** Site icons are drawn in greyscale (applied when drawing). */
    val faviconsGrayscale: Boolean = true,
    /** Custom start page background: the time its image was saved (0 = none); the file is `files/start-background.jpg`. */
    val startBackground: Long = 0,
    /** Strength of the overlay on the background (index into `StartBackground.DIM_LEVELS`). */
    val startBackgroundDim: Int = StartBackground.DEFAULT_DIM,
    /** The background image is drawn in greyscale (applied when drawing). */
    val startBackgroundGrayscale: Boolean = true,
    /** Sync file chosen by the user (a content:// URI with a persisted permission); empty = sync off. */
    val syncUri: String = "",
    /** HTTPS-Only mode: http:// pages are loaded over https://, with a warning page when a site does not support it. */
    val httpsOnly: Boolean = false,
    /** "Clear data on exit": names of [ExitData] (see [ClearOnExit] for when it runs). Empty = off. */
    val clearOnExit: List<String> = emptyList(),
    /** Private tabs ask for biometrics / the screen lock when the app comes back after [privateLockDelaySec] in the background. */
    val privateLock: Boolean = false,
    /** Seconds in the background before private tabs lock (one of [PRIVATE_LOCK_DELAYS]; 0 = every time). */
    val privateLockDelaySec: Int = 60,
    /** While a private tab is on screen: no screenshots / screen recording, blank thumbnail in Recents (FLAG_SECURE). */
    val privateSecure: Boolean = true,
    /**
     * WebView without separate profiles only (private tabs share cookies and storage with normal tabs there): when the
     * last private tab closes, ALL cookies and site storage are deleted (this signs you out of sites in normal tabs).
     */
    val privateClearShared: Boolean = false,
    /** Userscripts may also run in private tabs (each script's own switch still applies). */
    val userscriptsInPrivate: Boolean = false,
    /** On-device AI (summary, questions about a page; Gemini Nano through AICore). On by default; only offered where the phone supports it. */
    val aiEnabled: Boolean = true,
    /** Extra filter lists (https URLs) downloaded and updated with the built-in ones. */
    val customFilterLists: List<String> = emptyList(),
    /** Pages report their data, CPU and media use to the app (estimates of what each tab costs; see `cost/`). */
    val pageCostEnabled: Boolean = true,
    /** Hidden tabs that keep the CPU busy get their timers slowed down (needs [pageCostEnabled]). */
    val throttleBackgroundTabs: Boolean = true,
    /**
     * Separate identity per site: every site (registrable domain, or a group of linked sites) gets a WebView profile of
     * its own, so cookies and storage are not shared between sites. Needs a WebView with profiles; can sign you out.
     */
    val siteIsolation: Boolean = false,
    /** The user's groups of sites that share one identity (site keys; see `IdentityGroups`), on top of the built-in ones. */
    val identityLinks: List<List<String>> = emptyList(),
    /** Site profiles not used for this many days are deleted (one of [IDENTITY_KEEP_DAYS]; 0 = never). */
    val identityKeepDays: Int = 30,
    /** At most this many site profiles are kept; the least recently used go first (one of [IDENTITY_MAX_PROFILES]). */
    val identityMaxProfiles: Int = 24,
    /** Fingerprint randomization (noise on canvas / WebGL / audio readbacks); null = not chosen: follows [siteIsolation]. */
    val fingerprintRandomization: Boolean? = null,
    /** Sites (site keys) the fingerprint randomization leaves alone. */
    val fingerprintExceptions: List<String> = emptyList(),
    /** Global Privacy Control: tell sites not to sell or share the visitor's data (see `GlobalPrivacyControl`). */
    val globalPrivacyControl: Boolean = true,
    /** Sites (site keys) whose pages may use cookies of other sites embedded in them (see `ThirdPartyCookies`). */
    val thirdPartyCookieSites: List<String> = emptyList(),
    /** Sites (site keys) that open as "desktop site" (see `SiteDesktop`). */
    val desktopSites: List<String> = emptyList(),
    /** Tabs not opened for this many days are archived (one of [ARCHIVE_TAB_DAYS]; 0 = never). */
    val archiveTabsAfterDays: Int = 0,
    /** Data saver: pages without images, video only after a tap (see [DataSaver]). Older settings read as off. */
    val dataSaver: DataSaverMode = DataSaverMode.OFF,
) {
    /** Template (`{query}`) used by the address bar for text that is not a URL. */
    val searchTemplate: String
        get() = if (searchEngine == SearchEngine.CUSTOM) customSearchUrl else searchEngine.template ?: UrlUtils.DEFAULT_SEARCH_TEMPLATE

    /** The address bar's row as a valid layout. */
    val barLayout: List<BarItem>
        get() = BarLayout.parse(barItems)

    /** A swipe to the right on the address bar opens the tab sidebar (the NEW gestures): it replaces the tab counter. */
    val swipeOpensTabs: Boolean
        get() = GestureBindings.resolve(this)[BarGesture.SWIPE_RIGHT] == GestureAction.TAB_SIDEBAR

    /** The elements the bar draws (see [BarLayout.shown]). */
    val shownBarLayout: List<BarItem>
        get() = BarLayout.shown(barLayout, swipeOpensTabs, tabsButtonChosen)

    /** URL loaded into a new tab, or null for a blank tab. */
    val newTabUrl: String?
        get() = if (newTabPage == NewTabPage.HOMEPAGE && homepageUrl.isNotBlank()) homepageUrl else null

    companion object {
        const val DEFAULT_CUSTOM_SEARCH_URL = "https://example.com/search?q={query}"
        const val DEFAULT_READER_FONT_SIZE = 18
        /** Blur of the MATERIAL style by default (50 % = 20 dp, the radius it always had). */
        const val DEFAULT_BLUR_STRENGTH = 50
        /** [cornerRounding] of a user who had the old "Rounded corners" switch on (the same radii as then). */
        const val LEGACY_ROUNDED_CORNERS = 50
        val READER_FONT_RANGE = 14..30
        val TEXT_ZOOM_STEPS = listOf(50, 60, 67, 75, 85, 100, 115, 130, 150, 175, 200)
        const val MAX_HIDDEN_TOP_SITES = 200
        const val MAX_PINNED = 12
        val PRIVATE_LOCK_DELAYS = listOf(0, 60, 300, 900)
        const val MAX_FILTER_LISTS = 20
        val IDENTITY_KEEP_DAYS = listOf(7, 30, 90, 0)
        val IDENTITY_MAX_PROFILES = listOf(8, 16, 24, 48)
        const val MAX_FINGERPRINT_EXCEPTIONS = 200
        const val MAX_COOKIE_SITES = 200
        val ARCHIVE_TAB_DAYS = listOf(0, 1, 7, 30)
    }
}

object SettingsCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true // unknown enum value -> default
    }

    /** Custom engine URL rule of the desktop app: http(s), at most 2048 chars, contains `{query}`. */
    fun isValidSearchUrl(value: String): Boolean {
        val v = value.trim()
        return v.length <= 2048 && v.contains("{query}") && UrlUtils.isHttpUrl(v) && !v.any { it.isWhitespace() }
    }

    fun isValidHomepage(value: String): Boolean {
        val v = value.trim()
        return v.length <= 2048 && UrlUtils.isHttpUrl(v) && !v.any { it.isWhitespace() }
    }

    /** A custom filter list: https only, at most 2048 chars, no spaces, a real host. */
    fun isValidFilterListUrl(value: String): Boolean {
        val v = value.trim()
        if (v.length > 2048 || v.any { it.isWhitespace() } || !v.startsWith("https://", ignoreCase = true)) return false
        val host = v.substring(8).substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').substringBefore(':')
        return host.isNotEmpty() && host.contains('.') && host.all { it.isLetterOrDigit() || it == '.' || it == '-' }
    }

    fun encode(settings: AppSettings): String = json.encodeToString(AppSettings.serializer(), sanitize(settings))

    /** Null when the text is not valid JSON; otherwise always a consistent settings object. */
    fun decode(text: String): AppSettings? =
        runCatching { sanitize(migrate(json.decodeFromString(AppSettings.serializer(), text))) }.getOrNull()

    /** 0.2.0 `webDarkMode` -> page theme settings, keeping what the user saw: AUTO/FORCE followed the app's mode. */
    fun migrate(settings: AppSettings): AppSettings {
        // The old on/off "Rounded corners" became a 0..100 % amount: on = the same radii as before (50 %).
        val s = if (settings.roundedCorners) {
            settings.copy(roundedCorners = false, cornerRounding = settings.cornerRounding.takeIf { it > 0 } ?: AppSettings.LEGACY_ROUNDED_CORNERS)
        } else settings
        return migratePageTheme(s)
    }

    private fun migratePageTheme(s: AppSettings): AppSettings = when (s.webDarkMode) {
        null -> s
        "OFF" -> s.copy(pageThemeMode = ThemeMode.LIGHT, darkenPages = false, webDarkMode = null)
        "FORCE" -> s.copy(pageThemeMode = s.themeMode, darkenPages = true, webDarkMode = null)
        else -> s.copy(pageThemeMode = s.themeMode, darkenPages = false, webDarkMode = null)
    }

    fun sanitize(s: AppSettings): AppSettings {
        val custom = s.customSearchUrl.trim().takeIf(::isValidSearchUrl) ?: AppSettings.DEFAULT_CUSTOM_SEARCH_URL
        val home = s.homepageUrl.trim().takeIf(::isValidHomepage).orEmpty()
        val customTheme = s.customTheme?.let(CustomThemes::sanitize)
        return GestureBindings.sanitize(s).copy(
            customSearchUrl = custom,
            homepageUrl = home,
            customTheme = customTheme,
            themeId = when {
                s.themeId == CustomThemes.ID -> if (customTheme != null) CustomThemes.ID else Themes.DEFAULT_ID
                Themes.isKnown(s.themeId) -> s.themeId
                else -> Themes.DEFAULT_ID
            },
            // A custom engine is only usable with a valid URL; the stored value is already validated above,
            // but if the user never configured one the default engine is safer than example.com.
            searchEngine = if (s.searchEngine == SearchEngine.CUSTOM && custom == AppSettings.DEFAULT_CUSTOM_SEARCH_URL) SearchEngine.GOOGLE else s.searchEngine,
            newTabPage = if (s.newTabPage == NewTabPage.HOMEPAGE && home.isEmpty()) NewTabPage.BLANK else s.newTabPage,
            textZoom = s.textZoom.coerceIn(50, 300),
            cornerRounding = s.cornerRounding.coerceIn(0, 100),
            blurStrength = s.blurStrength.coerceIn(0, 100),
            searchShortcuts = s.searchShortcuts?.let(SearchShortcuts::sanitize),
            readerFontSize = s.readerFontSize.coerceIn(AppSettings.READER_FONT_RANGE.first, AppSettings.READER_FONT_RANGE.last),
            pinnedSites = s.pinnedSites.filter { UrlUtils.isHttpUrl(it.url) && it.url.length <= 2048 }
                .distinctBy { it.url }.take(AppSettings.MAX_PINNED).map { it.copy(title = it.title.take(200)) },
            startBackground = s.startBackground.coerceAtLeast(0),
            startBackgroundDim = StartBackground.clampDim(s.startBackgroundDim),
            menuOrder = MenuLayout.sanitizeOrder(s.menuOrder),
            menuHidden = MenuLayout.sanitizeHidden(s.menuHidden),
            menuTileSizes = MenuLayout.sanitizeSizes(s.menuTileSizes),
            barItems = BarLayout.ids(BarLayout.parse(s.barItems)),
            clearOnExit = ClearOnExit.ids(ClearOnExit.parse(s.clearOnExit)),
            privateLockDelaySec = s.privateLockDelaySec.takeIf { it in AppSettings.PRIVATE_LOCK_DELAYS } ?: 60,
            customFilterLists = s.customFilterLists.map { it.trim() }.filter(::isValidFilterListUrl).distinct().take(AppSettings.MAX_FILTER_LISTS),
            identityLinks = com.voluene.monobrowser.browser.IdentityGroups.sanitizeLinks(s.identityLinks),
            identityKeepDays = s.identityKeepDays.takeIf { it in AppSettings.IDENTITY_KEEP_DAYS } ?: 30,
            identityMaxProfiles = s.identityMaxProfiles.takeIf { it in AppSettings.IDENTITY_MAX_PROFILES } ?: 24,
            fingerprintExceptions = s.fingerprintExceptions.mapNotNull { com.voluene.monobrowser.browser.SiteKey.ofInput(it) }.distinct()
                .take(AppSettings.MAX_FINGERPRINT_EXCEPTIONS),
            thirdPartyCookieSites = s.thirdPartyCookieSites.mapNotNull { com.voluene.monobrowser.browser.SiteKey.ofInput(it) }.distinct()
                .takeLast(AppSettings.MAX_COOKIE_SITES),
            desktopSites = s.desktopSites.mapNotNull { com.voluene.monobrowser.browser.SiteDesktop.key(it) }.distinct()
                .takeLast(com.voluene.monobrowser.browser.SiteDesktop.MAX_SITES),
            archiveTabsAfterDays = s.archiveTabsAfterDays.takeIf { it in AppSettings.ARCHIVE_TAB_DAYS } ?: 0,
            hiddenTopSites = s.hiddenTopSites.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
                .takeLast(AppSettings.MAX_HIDDEN_TOP_SITES),
        )
    }
}

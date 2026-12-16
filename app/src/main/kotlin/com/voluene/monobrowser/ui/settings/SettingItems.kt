package com.voluene.monobrowser.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxWidth
import com.voluene.monobrowser.R
import com.voluene.monobrowser.adblock.ListsState as State
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.search.SearchSuggestions
import com.voluene.monobrowser.settings.AppLanguage
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.LinkLongPress
import com.voluene.monobrowser.settings.CustomThemes
import com.voluene.monobrowser.settings.NewTabPage
import com.voluene.monobrowser.settings.SearchEngine
import com.voluene.monobrowser.settings.SettingsItem
import com.voluene.monobrowser.settings.StartupMode
import com.voluene.monobrowser.settings.TabBarMode
import com.voluene.monobrowser.settings.TabSidebarStyle
import com.voluene.monobrowser.settings.ThemeMode
import com.voluene.monobrowser.settings.Themes
import com.voluene.monobrowser.settings.ToolbarPosition
import com.voluene.monobrowser.settings.UiStyle
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.update.UpdateNotesSheet
import com.voluene.monobrowser.ui.update.updateStatusText
import com.voluene.monobrowser.update.UpdatePhase
import com.voluene.monobrowser.settings.Palettes

/** What an item needs from the screen around it: the manager, the live settings, navigation and the shared dialogs. */
internal class SettingsEnv(
    val manager: TabManager,
    val settings: AppSettings,
    val onOpenUrl: (String) -> Unit,
    /** Opens a sub-page. */
    val open: (Page) -> Unit,
    /** Opens one of the choice / text dialogs of [SettingsDialogs] by key. */
    val showDialog: (String) -> Unit,
    val showClearData: () -> Unit,
    val showClearOnExit: () -> Unit,
    val showSyncSetup: () -> Unit,
    val showSyncStop: () -> Unit,
    /** Opens the options of the paired device with this id (rename / forget). */
    val showDevice: (String) -> Unit,
    val names: SettingsNames,
) {
    fun update(transform: (AppSettings) -> AppSettings) = manager.updateSettings(transform)
}

/** Display names of the enum choices (also used by the dialogs). */
internal class SettingsNames(
    val engines: Map<SearchEngine, String>,
    val startup: Map<StartupMode, String>,
    val newTab: Map<NewTabPage, String>,
    val languages: Map<AppLanguage, String>,
    val toolbar: Map<ToolbarPosition, String>,
    val tabBars: Map<TabBarMode, String>,
    val tabSidebarStyles: Map<TabSidebarStyle, String>,
    val links: Map<LinkLongPress, String>,
    val modes: Map<ThemeMode, String>,
    val uiStyles: Map<UiStyle, String>,
    val barStyles: Map<com.voluene.monobrowser.settings.BarStyle, String>,
)

@Composable
internal fun rememberSettingsNames(): SettingsNames {
    // The names follow the app's language: rebuilt when the configuration (locale, scale) changes instead of on
    // every recomposition.
    val context = androidx.compose.ui.platform.LocalContext.current
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    return remember(context, configuration) {
        fun text(id: Int): String = context.getString(id)
        SettingsNames(
            engines = mapOf(
                *SearchEngine.entries.filter { it != SearchEngine.CUSTOM }.map { it to it.displayName }.toTypedArray(),
                SearchEngine.CUSTOM to text(R.string.settings_engine_custom),
            ),
            startup = mapOf(StartupMode.RESTORE to text(R.string.settings_startup_restore), StartupMode.NEWTAB to text(R.string.settings_startup_newtab)),
            newTab = mapOf(NewTabPage.BLANK to text(R.string.settings_newtab_blank), NewTabPage.HOMEPAGE to text(R.string.settings_newtab_homepage)),
            languages = mapOf(AppLanguage.SYSTEM to text(R.string.settings_language_system), AppLanguage.PL to "Polski", AppLanguage.EN to "English"),
            toolbar = mapOf(ToolbarPosition.AUTO to text(R.string.settings_toolbar_auto), ToolbarPosition.BOTTOM to text(R.string.settings_toolbar_bottom), ToolbarPosition.TOP to text(R.string.settings_toolbar_top)),
            tabBars = mapOf(TabBarMode.TOP to text(R.string.settings_tabbar_top), TabBarMode.SIDE to text(R.string.settings_tabbar_side), TabBarMode.OFF to text(R.string.settings_tabbar_off)),
            tabSidebarStyles = mapOf(TabSidebarStyle.GRID to text(R.string.tabprev_grid), TabSidebarStyle.LARGE to text(R.string.tabprev_large), TabSidebarStyle.ROWS to text(R.string.tabprev_rows)),
            links = mapOf(LinkLongPress.GLANCE to text(R.string.settings_link_glance), LinkLongPress.MENU to text(R.string.settings_link_menu)),
            modes = mapOf(ThemeMode.SYSTEM to text(R.string.settings_mode_system), ThemeMode.LIGHT to text(R.string.settings_mode_light), ThemeMode.DARK to text(R.string.settings_mode_dark)),
            uiStyles = mapOf(UiStyle.MATERIAL to text(R.string.ui_style_material), UiStyle.MONO to text(R.string.ui_style_mono)),
            barStyles = mapOf(
                com.voluene.monobrowser.settings.BarStyle.AUTO to text(R.string.bar_style_auto),
                com.voluene.monobrowser.settings.BarStyle.FLOATING to text(R.string.bar_style_floating),
                com.voluene.monobrowser.settings.BarStyle.DOCKED to text(R.string.bar_style_docked),
            ),
        )
    }
}

/**
 * Draws one settings item (a row, or a few inseparable rows). Items that do not apply right now (a custom search address
 * with another engine, sync details before sync is set up, update rows in a build without updates) draw nothing.
 * Every row filters itself by the search text, so the same function serves a category page and the search results.
 */
@Composable
internal fun SettingItem(item: SettingsItem, env: SettingsEnv) {
    val settings = env.settings
    val names = env.names
    val manager = env.manager
    when (item) {
        // ---- General ----
        SettingsItem.SEARCH_ENGINE -> {
            SettingRow(stringResource(R.string.settings_search_engine), names.engines[settings.searchEngine], onClick = { env.showDialog("engine") })
            if (settings.searchEngine == SearchEngine.CUSTOM) {
                SettingRow(stringResource(R.string.settings_custom_url), settings.customSearchUrl, onClick = { env.showDialog("customUrl") })
            }
        }
        SettingsItem.SEARCH_SUGGESTIONS -> if (SearchSuggestions.url(settings.searchEngine, "x", "en") != null) {
            SwitchRow(stringResource(R.string.settings_suggestions), stringResource(R.string.settings_suggestions_hint), settings.searchSuggestions) { v -> env.update { it.copy(searchSuggestions = v) } }
        }
        SettingsItem.STARTUP -> SettingRow(stringResource(R.string.settings_startup), names.startup[settings.startupMode], onClick = { env.showDialog("startup") })
        SettingsItem.LANGUAGE -> SettingRow(stringResource(R.string.settings_language), names.languages[settings.language], onClick = { env.showDialog("language") })
        SettingsItem.DEFAULT_BROWSER -> {
            // Checked again whenever the screen comes back (the user may have changed it in the system settings).
            val context = LocalContext.current
            val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
            // The role / PackageManager query is a binder call: made off the main thread, not during composition.
            var resumes by remember { mutableStateOf(0) }
            androidx.compose.runtime.DisposableEffect(lifecycle) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumes++
                }
                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer) }
            }
            val isDefault by androidx.compose.runtime.produceState(initialValue = false, resumes) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.voluene.monobrowser.ui.onboarding.DefaultBrowser.isDefault(context)
                }
            }
            val request = com.voluene.monobrowser.ui.onboarding.rememberDefaultBrowserRequest()
            if (isDefault) {
                SettingRow(stringResource(R.string.settings_default_browser), stringResource(R.string.settings_default_browser_done))
            } else {
                SettingRow(stringResource(R.string.settings_default_browser), stringResource(R.string.settings_default_browser_hint), onClick = request)
            }
        }

        // ---- Start page (the page rows only apply while a new tab shows the start page, not a home page) ----
        SettingsItem.NEWTAB_PAGE -> {
            SettingRow(stringResource(R.string.settings_newtab_page), names.newTab[settings.newTabPage], onClick = { env.showDialog("newtab") })
            if (settings.newTabPage == NewTabPage.HOMEPAGE) {
                SettingRow(stringResource(R.string.settings_homepage_url), settings.homepageUrl.ifEmpty { stringResource(R.string.settings_homepage_unset) }, onClick = { env.showDialog("homepage") })
            }
        }
        SettingsItem.TOP_SITES -> if (settings.newTabPage != NewTabPage.HOMEPAGE) {
            SwitchRow(stringResource(R.string.settings_top_sites), stringResource(R.string.settings_top_sites_hint), settings.showTopSites) { v -> env.update { it.copy(showTopSites = v) } }
            if (settings.hiddenTopSites.isNotEmpty()) {
                SettingRow(
                    stringResource(R.string.settings_restore_top_sites),
                    stringResource(R.string.settings_restore_top_sites_hint, settings.hiddenTopSites.size),
                    onClick = { env.update { it.copy(hiddenTopSites = emptyList()) } },
                )
            }
        }
        SettingsItem.START_BOOKMARKS -> if (settings.newTabPage != NewTabPage.HOMEPAGE) {
            val bookmarkData by manager.bookmarks.collectAsState()
            SwitchRow(stringResource(R.string.settings_start_bookmarks), stringResource(R.string.settings_start_bookmarks_hint), settings.showStartBookmarks) { v -> env.update { it.copy(showStartBookmarks = v) } }
            if (settings.showStartBookmarks) {
                SettingRow(
                    stringResource(R.string.settings_start_bookmarks_choose),
                    stringResource(R.string.settings_start_bookmarks_count, bookmarkData.startPage.size),
                    onClick = { env.open(Page.StartPicker) },
                )
            }
        }
        SettingsItem.FAVICONS -> if (settings.newTabPage != NewTabPage.HOMEPAGE) {
            SwitchRow(stringResource(R.string.settings_favicons), stringResource(R.string.settings_favicons_hint), settings.showFavicons) { v -> env.update { it.copy(showFavicons = v) } }
            if (settings.showFavicons) {
                SwitchRow(stringResource(R.string.settings_favicons_gray), null, settings.faviconsGrayscale) { v -> env.update { it.copy(faviconsGrayscale = v) } }
            }
        }
        SettingsItem.START_BACKGROUND -> if (settings.newTabPage != NewTabPage.HOMEPAGE) {
            SettingRow(
                stringResource(R.string.settings_start_background),
                stringResource(if (settings.startBackground > 0) R.string.settings_start_background_set else R.string.settings_start_background_none),
                onClick = { env.open(Page.StartBackground) },
            )
        }
        SettingsItem.NEWTAB_FOCUS -> if (settings.newTabPage != NewTabPage.HOMEPAGE) {
            SwitchRow(stringResource(R.string.settings_newtab_focus), stringResource(R.string.settings_newtab_focus_hint), settings.newTabFocusAddress) { v -> env.update { it.copy(newTabFocusAddress = v) } }
        }

        // ---- Appearance ----
        SettingsItem.THEME -> SettingRow(
            stringResource(R.string.settings_theme),
            if (settings.themeId == CustomThemes.ID) stringResource(R.string.settings_theme_custom)
            else Themes.find(settings.themeId)?.name ?: defaultThemeName(settings),
            onClick = { env.open(Page.Theme) },
        )
        SettingsItem.UI_STYLE -> SettingRow(
            stringResource(R.string.settings_ui_style),
            names.uiStyles[settings.uiStyle],
            onClick = { env.showDialog("uiStyle") },
        )
        // Rounded corners are an option of the MONO look; MATERIAL is always rounded.
        SettingsItem.ROUNDED_CORNERS -> if (settings.uiStyle == UiStyle.MONO) SwitchRow(stringResource(R.string.settings_rounded), stringResource(R.string.settings_rounded_hint), settings.roundedCorners) { v -> env.update { it.copy(roundedCorners = v) } }
        SettingsItem.MODE -> SettingRow(stringResource(R.string.settings_mode), names.modes[settings.themeMode], onClick = { env.showDialog("mode") })
        SettingsItem.PALETTE -> PaletteRow(settings) { palette -> env.update { Palettes.choose(it, palette) } }
        SettingsItem.TOOLBAR_POSITION -> SettingRow(stringResource(R.string.settings_toolbar), names.toolbar[settings.toolbarPosition], onClick = { env.showDialog("toolbar") })
        SettingsItem.BAR_STYLE -> SettingRow(stringResource(R.string.settings_bar_style), names.barStyles[settings.barStyle], onClick = { env.showDialog("barStyle") })
        SettingsItem.TAB_BAR -> SettingRow(stringResource(R.string.settings_tabbar), names.tabBars[settings.tabBar], onClick = { env.showDialog("tabBar") })
        SettingsItem.TAB_SIDEBAR_STYLE -> SettingRow(stringResource(R.string.settings_tabprev_style), names.tabSidebarStyles[settings.tabSidebarStyle], onClick = { env.showDialog("tabSidebarStyle") })
        SettingsItem.BAR_LAYOUT -> SettingRow(stringResource(R.string.settings_bar_layout), null, onClick = { env.open(Page.BarLayout) })
        SettingsItem.MENU_LAYOUT -> SettingRow(stringResource(R.string.settings_menu_layout), null, onClick = { env.open(Page.MenuLayout) })
        SettingsItem.ALWAYS_SHOW_BAR -> SwitchRow(stringResource(R.string.settings_always_show_bar), stringResource(R.string.settings_always_show_bar_hint), settings.alwaysShowBar) { v -> env.update { it.copy(alwaysShowBar = v) } }
        SettingsItem.FULL_ADDRESS -> SwitchRow(stringResource(R.string.settings_full_address), stringResource(R.string.settings_full_address_hint), settings.showFullAddress) { v -> env.update { it.copy(showFullAddress = v) } }

        // ---- Tabs and gestures ----
        SettingsItem.LINK_LONG_PRESS -> SettingRow(stringResource(R.string.settings_link_longpress), names.links[settings.linkLongPress], onClick = { env.showDialog("linkLongPress") })
        SettingsItem.GESTURES -> SettingRow(stringResource(R.string.settings_gestures), stringResource(R.string.settings_gestures_hint), onClick = { env.open(Page.Gestures) })
        SettingsItem.GESTURE_TIPS -> SettingRow(stringResource(R.string.tips_title), stringResource(R.string.tips_hint), onClick = { env.open(Page.Tips) })
        SettingsItem.PAGE_COST -> SettingRow(stringResource(R.string.cost_title), stringResource(R.string.settings_cost_hint), onClick = { env.open(Page.Cost) })
        SettingsItem.PAGE_COST_MEASURE -> SwitchRow(stringResource(R.string.settings_cost_measure), stringResource(R.string.settings_cost_measure_hint), settings.pageCostEnabled) { v -> env.update { it.copy(pageCostEnabled = v) } }
        SettingsItem.THROTTLE_BACKGROUND -> SettingRow(
            stringResource(R.string.settings_throttle), stringResource(R.string.settings_throttle_hint), enabled = settings.pageCostEnabled,
            onClick = { env.update { it.copy(throttleBackgroundTabs = !it.throttleBackgroundTabs) } },
        ) { com.voluene.monobrowser.ui.common.MonoSwitch(settings.throttleBackgroundTabs && settings.pageCostEnabled, { v -> env.update { it.copy(throttleBackgroundTabs = v) } }) }

        // ---- Pages ----
        SettingsItem.PAGE_THEME -> SettingRow(stringResource(R.string.settings_page_theme), names.modes[settings.pageThemeMode], onClick = { env.showDialog("pageMode") })
        SettingsItem.DARKEN_PAGES -> SwitchRow(stringResource(R.string.settings_darken_pages), stringResource(R.string.settings_darken_pages_hint), settings.darkenPages) { v -> env.update { it.copy(darkenPages = v) } }
        SettingsItem.SITE_THEMES -> {
            val siteThemes by manager.siteThemes.state.collectAsState()
            SettingRow(stringResource(R.string.settings_site_themes), stringResource(R.string.settings_site_themes_count, siteThemes.size), onClick = { env.open(Page.SiteThemes) })
        }
        SettingsItem.TEXT_SIZE -> SettingRow(stringResource(R.string.settings_text_size), stringResource(R.string.text_size_value, settings.textZoom), onClick = { env.showDialog("textSize") })
        SettingsItem.SITE_ZOOM -> {
            val zoom by manager.siteZoom.collectAsState()
            if (zoom.sites.isNotEmpty()) {
                SettingRow(
                    stringResource(R.string.settings_site_zoom_reset),
                    androidx.compose.ui.res.pluralStringResource(R.plurals.settings_site_zoom_count, zoom.sites.size, zoom.sites.size),
                    onClick = manager::resetAllSiteZoom,
                )
            } else {
                SettingRow(stringResource(R.string.settings_site_zoom_reset), stringResource(R.string.settings_site_zoom_none), enabled = false)
            }
        }
        SettingsItem.PIP -> SwitchRow(stringResource(R.string.settings_pip), stringResource(R.string.settings_pip_hint), settings.autoPictureInPicture) { v -> env.update { it.copy(autoPictureInPicture = v) } }
        SettingsItem.PIP_PAGE -> SwitchRow(stringResource(R.string.settings_pip_page), stringResource(R.string.settings_pip_page_hint), settings.pipWholePage) { v -> env.update { it.copy(pipWholePage = v) } }
        // Only where the screen can show HDR (the window's display; re-read when the app moves to another display).
        // Asked once per configuration (a display query), not on every recomposition of the list.
        SettingsItem.HDR_VIDEO -> {
            val context = androidx.compose.ui.platform.LocalContext.current
            val configuration = androidx.compose.ui.platform.LocalConfiguration.current
            val hdr = androidx.compose.runtime.remember(context, configuration) { com.voluene.monobrowser.browser.HdrDisplay.supported(context, configuration) }
            if (hdr) {
                SwitchRow(stringResource(R.string.settings_hdr_video), stringResource(R.string.settings_hdr_video_hint), settings.hdrVideo) { v -> env.update { it.copy(hdrVideo = v) } }
            }
        }

        // ---- AI on this device ----
        SettingsItem.AI_ENABLED -> SwitchRow(stringResource(R.string.settings_ai_enabled), stringResource(R.string.settings_ai_enabled_hint), settings.aiEnabled) { v ->
            env.update { it.copy(aiEnabled = v) }
            if (v) manager.refreshAiSupport(force = true)
        }
        SettingsItem.AI_STATUS -> if (settings.aiEnabled) {
            val model by manager.aiModel.collectAsState()
            val query = LocalSettingsQuery.current
            androidx.compose.runtime.LaunchedEffect(query.isBlank()) {
                if (query.isBlank()) manager.refreshAiModel()
            }
            val downloadable = model.availability?.status == com.voluene.monobrowser.ai.ModelStatus.DOWNLOADABLE && !model.downloading
            SettingRow(
                stringResource(R.string.settings_ai_status),
                com.voluene.monobrowser.ui.ai.modelStatusText(model),
                onClick = if (downloadable) ({ manager.downloadAiModel() }) else if (model.downloading) null else ({ manager.refreshAiModel() }),
            )
        }
        SettingsItem.AI_LANGUAGE -> if (settings.aiEnabled) {
            val language = java.util.Locale.forLanguageTag(manager.aiLanguage).let { it.getDisplayLanguage(it).replaceFirstChar { c -> c.titlecase(it) } }
            SettingRow(stringResource(R.string.settings_ai_language), stringResource(R.string.settings_ai_language_value, language))
        }
        SettingsItem.AI_INFO -> SettingRow(stringResource(R.string.settings_ai_info), stringResource(R.string.settings_ai_info_text))

        // ---- Privacy and blocking ----
        SettingsItem.ADBLOCK -> SwitchRow(stringResource(R.string.settings_adblock), stringResource(R.string.settings_adblock_hint), settings.adblockEnabled) { v -> env.update { it.copy(adblockEnabled = v) } }
        SettingsItem.EXCEPTIONS -> {
            val exceptions by manager.adBlocker.exceptions.hostsFlow.collectAsState()
            SettingRow(stringResource(R.string.settings_exceptions), stringResource(R.string.settings_exceptions_count, exceptions.size), onClick = { env.open(Page.Exceptions) })
        }
        SettingsItem.PERMISSIONS -> SettingRow(stringResource(R.string.settings_permissions), stringResource(R.string.settings_permissions_hint), onClick = { env.open(Page.Permissions) })
        SettingsItem.STRIP_TRACKING -> SwitchRow(stringResource(R.string.settings_strip_tracking), stringResource(R.string.settings_strip_tracking_hint), settings.stripTracking) { v -> env.update { it.copy(stripTracking = v) } }
        SettingsItem.CLEAR_DATA -> SettingRow(stringResource(R.string.settings_clear_data), stringResource(R.string.settings_clear_data_hint), onClick = env.showClearData)
        SettingsItem.RESET_STATS -> {
            SettingRow(stringResource(R.string.settings_reset_stats), stringResource(R.string.settings_reset_stats_hint), onClick = { manager.resetBlockStats() })
        }
        SettingsItem.PAGE_COST_RESET -> SettingRow(stringResource(R.string.settings_cost_reset), stringResource(R.string.settings_cost_reset_hint), onClick = { manager.resetPageCost() })
        SettingsItem.HTTPS_ONLY -> SwitchRow(stringResource(R.string.settings_https_only), stringResource(R.string.settings_https_only_hint), settings.httpsOnly) { v -> env.update { it.copy(httpsOnly = v) } }
        SettingsItem.CLEAR_ON_EXIT -> {
            val selection = com.voluene.monobrowser.settings.ClearOnExit.parse(settings.clearOnExit)
            val labels = exitDataLabels()
            SettingRow(
                stringResource(R.string.settings_clear_on_exit),
                if (selection.isEmpty()) stringResource(R.string.settings_clear_on_exit_off)
                else com.voluene.monobrowser.settings.ExitData.entries.filter { it in selection }.joinToString(", ") { labels.getValue(it) },
                onClick = env.showClearOnExit,
            )
        }
        SettingsItem.ADBLOCK_STATUS -> {
            val lists by manager.adBlocker.listsStatus.collectAsState()
            Section(stringResource(R.string.settings_section_adblock))
            val stateLabel = when (lists.state) {
                State.IDLE -> R.string.adblock_state_idle
                State.LOADING -> R.string.adblock_state_loading
                State.READY -> R.string.adblock_state_ready
                State.ERROR -> R.string.adblock_state_error
                State.WAITING_NETWORK -> R.string.adblock_state_waiting_network
                State.WAITING_WIFI -> R.string.adblock_state_waiting_wifi
            }
            SettingRow(stringResource(R.string.adblock_status), stringResource(stateLabel))
        }
        SettingsItem.ADBLOCK_LISTS -> {
            val lists by manager.adBlocker.listsStatus.collectAsState()
            SettingRow(stringResource(R.string.adblock_lists), stringResource(R.string.adblock_lists_count, lists.listsOnDisk, lists.listsTotal))
        }
        SettingsItem.ADBLOCK_LAST_UPDATE -> {
            val lists by manager.adBlocker.listsStatus.collectAsState()
            SettingRow(
                stringResource(R.string.adblock_last_update),
                if (lists.lastUpdateMs > 0) formatTime(lists.lastUpdateMs) else stringResource(R.string.adblock_never),
            )
        }
        SettingsItem.ADBLOCK_UPDATE_NOW -> {
            val lists by manager.adBlocker.listsStatus.collectAsState()
            SettingRow(stringResource(R.string.adblock_update_now), stringResource(R.string.adblock_update_now_hint), enabled = !lists.updating, onClick = manager.adBlocker::updateListsNow)
        }
        SettingsItem.PRIVATE_LOCK -> {
            Section(stringResource(R.string.settings_section_private))
            val context = LocalContext.current
            // Without a screen lock there is nothing to ask for: the switch is off and says why.
            val secure = remember { context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure == true }
            SettingRow(
                stringResource(R.string.settings_private_lock),
                stringResource(if (secure) R.string.settings_private_lock_hint else R.string.settings_private_lock_no_screen_lock),
                enabled = secure, onClick = { env.update { it.copy(privateLock = !it.privateLock) } },
            ) { com.voluene.monobrowser.ui.common.MonoSwitch(settings.privateLock && secure, { v -> env.update { it.copy(privateLock = v) } }) }
            if (settings.privateLock && secure) {
                SettingRow(stringResource(R.string.settings_private_lock_delay), privateLockDelayLabel(settings.privateLockDelaySec), onClick = { env.showDialog("privateLockDelay") })
            }
        }
        SettingsItem.PRIVATE_SECURE -> SwitchRow(stringResource(R.string.settings_private_secure), stringResource(R.string.settings_private_secure_hint), settings.privateSecure) { v -> env.update { it.copy(privateSecure = v) } }
        SettingsItem.PRIVATE_CLEAR_SHARED -> if (manager.privateTabsShareData) {
            SwitchRow(stringResource(R.string.settings_private_clear_shared), stringResource(R.string.settings_private_clear_shared_hint), settings.privateClearShared) { v -> env.update { it.copy(privateClearShared = v) } }
        }
        SettingsItem.SITE_ISOLATION -> {
            Section(stringResource(R.string.settings_section_identity))
            val supported = manager.identitySupported
            SettingRow(
                stringResource(R.string.settings_site_isolation),
                stringResource(if (supported) R.string.settings_site_isolation_hint else R.string.settings_site_isolation_unsupported),
                enabled = supported, onClick = { env.update { it.copy(siteIsolation = !it.siteIsolation) } },
            ) { com.voluene.monobrowser.ui.common.MonoSwitch(settings.siteIsolation && supported, { v -> env.update { it.copy(siteIsolation = v) } }) }
        }
        SettingsItem.IDENTITY_LINKS -> if (settings.siteIsolation && manager.identitySupported) {
            SettingRow(
                stringResource(R.string.settings_identity_links),
                stringResource(R.string.settings_identity_links_summary, settings.identityLinks.size),
                onClick = { env.open(Page.IdentityLinks) },
            )
        }
        SettingsItem.IDENTITY_KEEP -> if (settings.siteIsolation && manager.identitySupported) {
            SettingRow(stringResource(R.string.settings_identity_keep), identityKeepLabel(settings.identityKeepDays), onClick = { env.showDialog("identityKeep") })
        }
        SettingsItem.IDENTITY_MAX -> if (settings.siteIsolation && manager.identitySupported) {
            SettingRow(stringResource(R.string.settings_identity_max), stringResource(R.string.settings_identity_count, settings.identityMaxProfiles), onClick = { env.showDialog("identityMax") })
        }
        SettingsItem.IDENTITY_CLEAR_ALL -> if (settings.siteIsolation && manager.identitySupported) {
            val profileCount by androidx.compose.runtime.produceState<Int?>(null, manager) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { manager.identityProfileCount() }
            }
            SettingRow(
                stringResource(R.string.settings_identity_clear_all),
                stringResource(R.string.settings_identity_clear_all_hint, profileCount ?: 0),
                onClick = { env.showDialog("identityClearAll") },
            )
        }
        SettingsItem.FINGERPRINT -> {
            val supported = manager.fingerprintSupported
            // Unset follows site isolation; touching the switch makes it an explicit choice.
            val on = (settings.fingerprintRandomization ?: settings.siteIsolation) && supported
            SettingRow(
                stringResource(R.string.settings_fingerprint),
                stringResource(if (supported) R.string.settings_fingerprint_hint else R.string.settings_fingerprint_unsupported),
                enabled = supported, onClick = { env.update { it.copy(fingerprintRandomization = !on) } },
            ) { com.voluene.monobrowser.ui.common.MonoSwitch(on, { v -> env.update { it.copy(fingerprintRandomization = v) } }) }
        }
        SettingsItem.FINGERPRINT_EXCEPTIONS -> if ((settings.fingerprintRandomization ?: settings.siteIsolation) && manager.fingerprintSupported) {
            SettingRow(
                stringResource(R.string.settings_fingerprint_exceptions),
                stringResource(R.string.settings_fingerprint_exceptions_count, settings.fingerprintExceptions.size),
                onClick = { env.open(Page.FingerprintExceptions) },
            )
        }
        SettingsItem.ADBLOCK_CUSTOM -> SettingRow(
            stringResource(R.string.adblock_custom),
            stringResource(R.string.adblock_custom_summary, settings.customFilterLists.size),
            onClick = { env.open(Page.FilterLists) },
        )
        SettingsItem.USERSCRIPTS -> {
            val scripts by manager.userscripts.scripts.collectAsState()
            SettingRow(stringResource(R.string.userscripts), stringResource(R.string.userscripts_summary, scripts.count { it.enabled }, scripts.size), onClick = { env.open(Page.Userscripts) })
        }
        SettingsItem.BACKUP -> SettingRow(stringResource(R.string.backup), stringResource(R.string.backup_hint), onClick = { env.open(Page.Backup) })
        SettingsItem.ADBLOCK_WIFI_ONLY -> SwitchRow(stringResource(R.string.adblock_wifi_only), stringResource(R.string.adblock_wifi_only_hint), settings.wifiOnlyListUpdates) { v -> env.update { it.copy(wifiOnlyListUpdates = v) } }

        // ---- Devices ----
        SettingsItem.DEVICES_ENABLE -> DevicesEnableRow(env)
        SettingsItem.DEVICES_NAME -> DevicesNameRow(env)
        SettingsItem.DEVICES_PAIR -> DevicesPairRow(env)
        SettingsItem.DEVICES_LIST -> DevicesListRows(env)

        // ---- Sync ----
        SettingsItem.SYNC_SETUP -> if (settings.syncUri.isBlank()) {
            SettingRow(stringResource(R.string.sync_setup), stringResource(R.string.sync_setup_hint), onClick = env.showSyncSetup)
        }
        SettingsItem.SYNC_FILE -> if (settings.syncUri.isNotBlank()) {
            val uri = settings.syncUri
            val described by androidx.compose.runtime.produceState<Pair<String, String>?>(null, uri) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { manager.sync.describe(uri) }
            }
            val label = described?.let { (name, provider) -> listOf(name, provider).filter { it.isNotBlank() }.joinToString("  ·  ") }.orEmpty().ifBlank { uri }
            SettingRow(stringResource(R.string.sync_file), label)
        }
        SettingsItem.SYNC_NOW -> if (settings.syncUri.isNotBlank()) {
            val status by manager.sync.status.collectAsState()
            val statusText = when {
                status.running -> stringResource(R.string.sync_running)
                status.error == com.voluene.monobrowser.sync.SyncError.NO_ACCESS -> stringResource(R.string.sync_error_access)
                status.error == com.voluene.monobrowser.sync.SyncError.NOT_A_SYNC_FILE -> stringResource(R.string.sync_error_format)
                status.error == com.voluene.monobrowser.sync.SyncError.IO -> stringResource(R.string.sync_error_io)
                status.lastSyncAt > 0 -> stringResource(R.string.sync_last, formatTime(status.lastSyncAt)) +
                    (status.lastWriter.takeIf { it.isNotBlank() }?.let { "  ·  " + stringResource(R.string.sync_written_by, it) } ?: "")
                else -> stringResource(R.string.sync_never)
            }
            SettingRow(stringResource(R.string.sync_now), statusText, enabled = !status.running, onClick = { manager.sync.sync(force = true) })
        }
        SettingsItem.SYNC_WHAT -> if (settings.syncUri.isNotBlank()) {
            SettingRow(stringResource(R.string.sync_what), stringResource(R.string.sync_what_hint))
        }
        SettingsItem.SYNC_STOP -> if (settings.syncUri.isNotBlank()) {
            SettingRow(stringResource(R.string.sync_stop), stringResource(R.string.sync_stop_hint), onClick = env.showSyncStop)
        }

        // ---- About and updates ----
        SettingsItem.ABOUT_APP -> {
            val context = LocalContext.current
            val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
            SettingRow(stringResource(R.string.app_name), stringResource(R.string.about_version, version)) {
                com.voluene.monobrowser.ui.common.AppLogo(size = 40.dp)
            }
        }
        SettingsItem.CRASH_REPORT -> {
            // Only when the app crashed since the report was last deleted (local file, nothing is sent anywhere).
            var deleted by remember { mutableStateOf(false) }
            val report by androidx.compose.runtime.produceState<String?>(null) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { manager.crashReport() }
            }
            if (report != null && !deleted) {
                SettingRow(stringResource(R.string.crash_report_title), stringResource(R.string.crash_report_hint), onClick = manager::shareCrashReport) {
                    MonoButton(stringResource(R.string.crash_report_delete), {
                        manager.deleteCrashReport()
                        deleted = true
                    })
                }
            }
        }
        SettingsItem.UPDATE_AUTO -> if (manager.updater.enabled) {
            SwitchRow(stringResource(R.string.update_auto), stringResource(R.string.update_auto_hint), settings.autoUpdateCheck) { v -> env.update { it.copy(autoUpdateCheck = v) } }
        }
        SettingsItem.UPDATE_CURRENT -> if (manager.updater.enabled) {
            SettingRow(stringResource(R.string.update_current), manager.updater.currentVersionName)
        }
        SettingsItem.UPDATE_LATEST -> if (manager.updater.enabled) {
            val status by manager.updater.status.collectAsState()
            SettingRow(
                stringResource(R.string.update_latest),
                status.release?.version ?: if (status.phase == UpdatePhase.UP_TO_DATE) manager.updater.currentVersionName else stringResource(R.string.update_latest_unknown),
            )
        }
        SettingsItem.UPDATE_LAST_CHECK -> if (manager.updater.enabled) {
            val status by manager.updater.status.collectAsState()
            SettingRow(
                stringResource(R.string.update_last_check),
                if (status.lastCheckMs > 0) formatTime(status.lastCheckMs) else stringResource(R.string.adblock_never),
            )
        }
        SettingsItem.UPDATE_CHECK_NOW -> if (manager.updater.enabled) {
            val status by manager.updater.status.collectAsState()
            val busy = status.phase == UpdatePhase.CHECKING || status.phase.isBusy
            SettingRow(stringResource(R.string.update_check_now), updateStatusText(status), enabled = !busy, onClick = manager.updater::checkNow)
        }
        SettingsItem.UPDATE_INSTALL -> if (manager.updater.enabled) {
            val updater = manager.updater
            val status by updater.status.collectAsState()
            val release = status.release
            if (release != null && status.phase in setOf(UpdatePhase.AVAILABLE, UpdatePhase.FAILED, UpdatePhase.NEEDS_PERMISSION)) {
                SettingRow(stringResource(R.string.update_install_version, release.version), onClick = updater::startUpdate) {
                    MonoButton(stringResource(R.string.update_action_update), updater::startUpdate, inverted = true)
                }
            }
        }
        SettingsItem.UPDATE_NOTES -> if (manager.updater.enabled) {
            val updater = manager.updater
            val status by updater.status.collectAsState()
            val release = status.release
            if (release != null && status.phase in setOf(UpdatePhase.AVAILABLE, UpdatePhase.FAILED, UpdatePhase.NEEDS_PERMISSION)) {
                var showNotes by remember { mutableStateOf(false) }
                if (showNotes) UpdateNotesSheet(updater, release, env.onOpenUrl, onDismiss = { showNotes = false })
                SettingRow(stringResource(R.string.update_action_notes), release.version, onClick = { showNotes = true })
            }
        }
        SettingsItem.LICENSES -> SettingRow(stringResource(R.string.about_licenses), stringResource(R.string.about_licenses_hint), onClick = { env.open(Page.Licenses) })
        SettingsItem.WEBSITE -> SettingRow(stringResource(R.string.about_website), WEBSITE.removePrefix("https://"), onClick = { env.onOpenUrl(WEBSITE) })
    }
}

@Composable
internal fun exitDataLabels(): Map<com.voluene.monobrowser.settings.ExitData, String> = mapOf(
    com.voluene.monobrowser.settings.ExitData.HISTORY to stringResource(R.string.clear_history),
    com.voluene.monobrowser.settings.ExitData.COOKIES to stringResource(R.string.clear_cookies),
    com.voluene.monobrowser.settings.ExitData.CACHE to stringResource(R.string.clear_cache),
    com.voluene.monobrowser.settings.ExitData.SITE_STORAGE to stringResource(R.string.clear_storage),
    com.voluene.monobrowser.settings.ExitData.TABS to stringResource(R.string.clear_tabs),
)

/**
 * "Clear data on exit": what goes, and when (the hint explains what counts as leaving the app). Drawn by the settings
 * screen itself, not inside the list (a dialog inside a lazy list item would be measured without a height limit).
 */
@Composable
internal fun ClearOnExitDialog(manager: TabManager, onDismiss: () -> Unit) {
    val settings by manager.settings.collectAsState()
    val labels = exitDataLabels()
    val onToggle = { item: com.voluene.monobrowser.settings.ExitData ->
        manager.updateSettings { it.copy(clearOnExit = com.voluene.monobrowser.settings.ClearOnExit.toggle(it.clearOnExit, item)) }
    }
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    val selection = com.voluene.monobrowser.settings.ClearOnExit.parse(settings.clearOnExit)
    com.voluene.monobrowser.ui.common.MonoDialog(onDismiss) {
        androidx.compose.material3.Text(
            stringResource(R.string.settings_clear_on_exit), color = scheme.onBackground, fontSize = 18.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
        )
        androidx.compose.material3.Text(stringResource(R.string.settings_clear_on_exit_hint), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, lineHeight = 18.sp)
        com.voluene.monobrowser.settings.ExitData.entries.forEach { item ->
            com.voluene.monobrowser.ui.common.MonoCheckbox(item in selection, labels.getValue(item), { onToggle(item) })
        }
        MonoButton(stringResource(R.string.dialog_ok), onDismiss, androidx.compose.ui.Modifier.fillMaxWidth(), inverted = true)
    }
}

@Composable
internal fun privateLockDelayLabel(seconds: Int): String = stringResource(
    when (seconds) {
        0 -> R.string.private_lock_delay_0
        300 -> R.string.private_lock_delay_300
        900 -> R.string.private_lock_delay_900
        else -> R.string.private_lock_delay_60
    },
)

@Composable
internal fun identityKeepLabel(days: Int): String =
    if (days <= 0) stringResource(R.string.settings_identity_keep_never) else stringResource(R.string.settings_identity_keep_days, days)

package com.voluene.monobrowser.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import com.voluene.monobrowser.R
import com.voluene.monobrowser.adblock.ListsState as State
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.search.SearchShortcuts
import com.voluene.monobrowser.search.SearchSuggestions
import com.voluene.monobrowser.settings.AppLanguage
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.LinkLongPress
import com.voluene.monobrowser.settings.ColourChoice
import com.voluene.monobrowser.settings.NewTabPage
import com.voluene.monobrowser.settings.SearchEngine
import com.voluene.monobrowser.settings.SettingsItem
import com.voluene.monobrowser.settings.StartupMode
import com.voluene.monobrowser.settings.TabBarMode
import com.voluene.monobrowser.settings.TabSidebarStyle
import com.voluene.monobrowser.settings.ThemeMode
import com.voluene.monobrowser.settings.ToolbarPosition
import com.voluene.monobrowser.settings.UiStyle
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.Reveal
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
    /** A sync waits for a decision about many deletions (see SyncError.MASS_DELETION). */
    val showSyncDeletions: () -> Unit,
    val showUpdateNotes: () -> Unit,
    /** Asks before showing the welcome screens again. */
    val showOnboardingAgain: () -> Unit,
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
    val dataSaver: Map<com.voluene.monobrowser.settings.DataSaverMode, String>,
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
            dataSaver = mapOf(
                com.voluene.monobrowser.settings.DataSaverMode.OFF to text(R.string.datasaver_off),
                com.voluene.monobrowser.settings.DataSaverMode.MOBILE to text(R.string.datasaver_mobile),
                com.voluene.monobrowser.settings.DataSaverMode.ALWAYS to text(R.string.datasaver_always),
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
            Reveal(settings.searchEngine == SearchEngine.CUSTOM) {
                SettingRow(stringResource(R.string.settings_custom_url), settings.customSearchUrl, onClick = { env.showDialog("customUrl") })
            }
        }
        SettingsItem.SEARCH_SUGGESTIONS -> if (SearchSuggestions.url(settings.searchEngine, "x", "en") != null) {
            SwitchRow(stringResource(R.string.settings_suggestions), stringResource(R.string.settings_suggestions_hint), settings.searchSuggestions) { v -> env.update { it.copy(searchSuggestions = v) } }
        }
        SettingsItem.SEARCH_SHORTCUTS -> {
            val keywords = SearchShortcuts.effective(settings.searchShortcuts).joinToString(", ") { it.keyword }
            SettingRow(
                stringResource(R.string.search_shortcuts),
                keywords.ifEmpty { stringResource(R.string.search_shortcuts_empty) },
                onClick = { env.open(Page.SearchShortcuts) },
            )
        }
        SettingsItem.STARTUP -> SettingRow(stringResource(R.string.settings_startup), names.startup[settings.startupMode], onClick = { env.showDialog("startup") })
        SettingsItem.LANGUAGE -> SettingRow(stringResource(R.string.settings_language), names.languages[settings.language], onClick = { env.showDialog("language") })
        SettingsItem.DEFAULT_BROWSER -> {
            // Checked again whenever the screen comes back (the user may have changed it in the system settings).
            val context = LocalContext.current
            val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
            // The role / PackageManager query is a binder call: made off the main thread, not during composition.
            var resumes by remember { mutableIntStateOf(0) }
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

        // ---- Tabs ----
        SettingsItem.ARCHIVE_TABS -> SettingRow(stringResource(R.string.archive_after), archiveAfterLabel(settings.archiveTabsAfterDays), onClick = { env.showDialog("archiveTabs") })

        // ---- New tab (the start page rows only apply while a new tab shows the start page, not a home page) ----
        SettingsItem.NEWTAB_PAGE -> {
            SettingRow(stringResource(R.string.settings_newtab_page), names.newTab[settings.newTabPage], onClick = { env.showDialog("newtab") })
            Reveal(settings.newTabPage == NewTabPage.HOMEPAGE) {
                SettingRow(stringResource(R.string.settings_homepage_url), settings.homepageUrl.ifEmpty { stringResource(R.string.settings_homepage_unset) }, onClick = { env.showDialog("homepage") })
            }
        }
        SettingsItem.TOP_SITES -> {
            val startPage = settings.newTabPage != NewTabPage.HOMEPAGE
            SwitchRow(stringResource(R.string.settings_top_sites), reasonUnless(startPage, R.string.settings_needs_start_page, R.string.settings_top_sites_hint), settings.showTopSites, startPage) { v -> env.update { it.copy(showTopSites = v) } }
            Reveal(startPage && settings.hiddenTopSites.isNotEmpty()) {
                SettingRow(
                    stringResource(R.string.settings_restore_top_sites),
                    stringResource(R.string.settings_restore_top_sites_hint, settings.hiddenTopSites.size),
                    onClick = { env.update { it.copy(hiddenTopSites = emptyList()) } },
                )
            }
        }
        SettingsItem.START_BOOKMARKS -> {
            val startPage = settings.newTabPage != NewTabPage.HOMEPAGE
            val bookmarkData by manager.bookmarks.collectAsState()
            SwitchRow(stringResource(R.string.settings_start_bookmarks), reasonUnless(startPage, R.string.settings_needs_start_page, R.string.settings_start_bookmarks_hint), settings.showStartBookmarks, startPage) { v -> env.update { it.copy(showStartBookmarks = v) } }
            SettingRow(
                stringResource(R.string.settings_start_bookmarks_choose),
                when {
                    !startPage -> stringResource(R.string.settings_needs_start_page)
                    !settings.showStartBookmarks -> stringResource(R.string.settings_needs_start_bookmarks)
                    else -> stringResource(R.string.settings_start_bookmarks_count, bookmarkData.startPage.size)
                },
                enabled = startPage && settings.showStartBookmarks,
                onClick = { env.open(Page.StartPicker) },
            )
        }
        SettingsItem.FAVICONS -> {
            val startPage = settings.newTabPage != NewTabPage.HOMEPAGE
            SwitchRow(stringResource(R.string.settings_favicons), reasonUnless(startPage, R.string.settings_needs_start_page, R.string.settings_favicons_hint), settings.showFavicons, startPage) { v -> env.update { it.copy(showFavicons = v) } }
            SwitchRow(
                stringResource(R.string.settings_favicons_gray),
                when {
                    !startPage -> stringResource(R.string.settings_needs_start_page)
                    !settings.showFavicons -> stringResource(R.string.settings_needs_favicons)
                    else -> null
                },
                settings.faviconsGrayscale, startPage && settings.showFavicons,
            ) { v -> env.update { it.copy(faviconsGrayscale = v) } }
        }
        SettingsItem.START_BACKGROUND -> {
            val startPage = settings.newTabPage != NewTabPage.HOMEPAGE
            SettingRow(
                stringResource(R.string.settings_start_background),
                reasonUnless(startPage, R.string.settings_needs_start_page, if (settings.startBackground > 0) R.string.settings_start_background_set else R.string.settings_start_background_none),
                enabled = startPage, onClick = { env.open(Page.StartBackground) },
            )
        }
        SettingsItem.NEWTAB_FOCUS -> {
            val startPage = settings.newTabPage != NewTabPage.HOMEPAGE
            SwitchRow(stringResource(R.string.settings_newtab_focus), reasonUnless(startPage, R.string.settings_needs_start_page, R.string.settings_newtab_focus_hint), settings.newTabFocusAddress, startPage) { v -> env.update { it.copy(newTabFocusAddress = v) } }
        }

        // ---- Appearance ----
        SettingsItem.UI_STYLE -> SettingRow(
            stringResource(R.string.settings_ui_style),
            names.uiStyles[settings.uiStyle],
            onClick = { env.showDialog("uiStyle") },
        )
        // Corner rounding belongs to the ORIGINAL (MONO) look, the blur to MATERIAL: each is shown only with its style.
        SettingsItem.ROUNDED_CORNERS -> Reveal(settings.uiStyle == UiStyle.MONO) {
            PercentSliderRow(stringResource(R.string.settings_rounded), stringResource(R.string.settings_rounded_hint), settings.cornerRounding) { v ->
                env.update { it.copy(cornerRounding = v) }
            }
        }
        SettingsItem.BLUR -> Reveal(settings.uiStyle == UiStyle.MATERIAL) {
            val supported = android.os.Build.VERSION.SDK_INT >= com.voluene.monobrowser.ui.theme.UiTokens.BLUR_MIN_SDK
            PercentSliderRow(
                stringResource(R.string.settings_blur),
                stringResource(if (supported) R.string.settings_blur_hint else R.string.settings_blur_unsupported),
                settings.blurStrength,
                enabled = supported,
            ) { v -> env.update { it.copy(blurStrength = v) } }
        }
        SettingsItem.MODE -> {
            val colours = ColourChoice.of(settings, android.os.Build.VERSION.SDK_INT)
            val value = if (colours.fixesLightDark) stringResource(R.string.settings2_mode_fixed, colourName(colours)) else names.modes[settings.themeMode]
            SettingRow(stringResource(R.string.settings_mode), value, enabled = !colours.fixesLightDark, onClick = { env.showDialog("mode") })
        }
        SettingsItem.PALETTE -> ColoursRow(settings, { palette -> env.update { Palettes.choose(it, palette) } }) { env.open(Page.Theme) }
        SettingsItem.TOOLBAR_POSITION -> SettingRow(stringResource(R.string.settings_toolbar), names.toolbar[settings.toolbarPosition], onClick = { env.showDialog("toolbar") })
        SettingsItem.BAR_STYLE -> SettingRow(stringResource(R.string.settings_bar_style), names.barStyles[settings.barStyle], onClick = { env.showDialog("barStyle") })
        SettingsItem.TAB_BAR -> SettingRow(stringResource(R.string.settings_tabbar), names.tabBars[settings.tabBar], onClick = { env.showDialog("tabBar") })
        SettingsItem.TAB_SIDEBAR_STYLE -> SettingRow(stringResource(R.string.settings_tabprev_style), names.tabSidebarStyles[settings.tabSidebarStyle], onClick = { env.showDialog("tabSidebarStyle") })
        SettingsItem.BAR_LAYOUT -> SettingRow(stringResource(R.string.settings_bar_layout), null, onClick = { env.open(Page.BarLayout) })
        SettingsItem.MENU_LAYOUT -> SettingRow(stringResource(R.string.settings_menu_layout), null, onClick = { env.open(Page.MenuLayout) })
        SettingsItem.ALWAYS_SHOW_BAR -> SwitchRow(stringResource(R.string.settings_always_show_bar), stringResource(R.string.settings_always_show_bar_hint), settings.alwaysShowBar) { v -> env.update { it.copy(alwaysShowBar = v) } }
        SettingsItem.FULL_ADDRESS -> SwitchRow(stringResource(R.string.settings_full_address), stringResource(R.string.settings_full_address_hint), settings.showFullAddress) { v -> env.update { it.copy(showFullAddress = v) } }

        // ---- Gestures ----
        SettingsItem.GESTURES -> SettingRow(stringResource(R.string.settings_gestures), stringResource(R.string.settings_gestures_hint), onClick = { env.open(Page.Gestures) })
        SettingsItem.GESTURE_TIPS -> SettingRow(stringResource(R.string.tips_title), stringResource(R.string.tips_hint), onClick = { env.open(Page.Tips) })

        // ---- Performance ----
        SettingsItem.PAGE_COST -> SettingRow(stringResource(R.string.cost_title), stringResource(R.string.settings_cost_hint), onClick = { env.open(Page.Cost) })
        SettingsItem.PAGE_COST_MEASURE -> SwitchRow(stringResource(R.string.settings_cost_measure), stringResource(R.string.settings_cost_measure_hint), settings.pageCostEnabled) { v -> env.update { it.copy(pageCostEnabled = v) } }
        SettingsItem.THROTTLE_BACKGROUND -> SwitchRow(
            stringResource(R.string.settings_throttle), reasonUnless(settings.pageCostEnabled, R.string.settings_needs_measure, R.string.settings_throttle_hint),
            settings.throttleBackgroundTabs && settings.pageCostEnabled, settings.pageCostEnabled,
        ) { v -> env.update { it.copy(throttleBackgroundTabs = v) } }
        SettingsItem.PAGE_COST_RESET -> SettingRow(stringResource(R.string.settings_cost_reset), stringResource(R.string.settings_cost_reset_hint), onClick = { manager.resetPageCost() })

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
        SettingsItem.READER_FONT -> SettingRow(stringResource(R.string.settings2_reader_size), stringResource(R.string.settings2_reader_size_value, settings.readerFontSize)) {
            // The same range and step as the reader's own A- / A+ buttons.
            val range = AppSettings.READER_FONT_RANGE
            fun step(delta: Int) = env.update { it.copy(readerFontSize = (it.readerFontSize + delta).coerceIn(range)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MonoButton("A\u2212", { step(-2) }, enabled = settings.readerFontSize > range.first)
                MonoButton("A+", { step(2) }, enabled = settings.readerFontSize < range.last)
            }
        }
        SettingsItem.READER_SERIF -> SwitchRow(stringResource(R.string.settings2_reader_serif), stringResource(R.string.settings2_reader_serif_hint), settings.readerSerif) { v -> env.update { it.copy(readerSerif = v) } }
        SettingsItem.LINK_LONG_PRESS -> SettingRow(stringResource(R.string.settings_link_longpress), names.links[settings.linkLongPress], onClick = { env.showDialog("linkLongPress") })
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
        } else {
            SettingRow(stringResource(R.string.settings_ai_status), stringResource(R.string.settings_needs_ai), enabled = false)
        }
        SettingsItem.AI_LANGUAGE -> {
            val language = java.util.Locale.forLanguageTag(manager.aiLanguage).let { it.getDisplayLanguage(it).replaceFirstChar { c -> c.titlecase(it) } }
            SettingRow(
                stringResource(R.string.settings_ai_language),
                if (settings.aiEnabled) stringResource(R.string.settings_ai_language_value, language) else stringResource(R.string.settings_needs_ai),
                enabled = settings.aiEnabled,
            )
        }
        SettingsItem.AI_INFO -> SettingRow(stringResource(R.string.settings_ai_info), stringResource(R.string.settings_ai_info_text))

        // ---- Ad blocking, privacy and security ----
        SettingsItem.ADBLOCK -> SwitchRow(stringResource(R.string.settings_adblock), stringResource(R.string.settings_adblock_hint), settings.adblockEnabled) { v -> env.update { it.copy(adblockEnabled = v) } }
        SettingsItem.EXCEPTIONS -> {
            val exceptions by manager.adBlocker.exceptions.hostsFlow.collectAsState()
            SettingRow(stringResource(R.string.settings_exceptions), stringResource(R.string.settings_exceptions_count, exceptions.size), onClick = { env.open(Page.Exceptions) })
        }
        SettingsItem.PERMISSIONS -> SettingRow(stringResource(R.string.settings_permissions), stringResource(R.string.settings_permissions_hint), onClick = { env.open(Page.Permissions) })
        SettingsItem.STRIP_TRACKING -> SwitchRow(stringResource(R.string.settings_strip_tracking), stringResource(R.string.settings_strip_tracking_hint), settings.stripTracking) { v -> env.update { it.copy(stripTracking = v) } }
        SettingsItem.GLOBAL_PRIVACY_CONTROL -> SwitchRow(stringResource(R.string.settings_gpc), stringResource(R.string.settings_gpc_hint), settings.globalPrivacyControl) { v -> env.update { it.copy(globalPrivacyControl = v) } }
        SettingsItem.CLEAR_DATA -> SettingRow(stringResource(R.string.settings_clear_data), stringResource(R.string.settings_clear_data_hint), onClick = env.showClearData)
        SettingsItem.RESET_STATS -> {
            SettingRow(stringResource(R.string.settings_reset_stats), stringResource(R.string.settings_reset_stats_hint), onClick = { manager.resetBlockStats() })
        }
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
        SettingsItem.ADBLOCK_CARD -> {
            val lists by manager.adBlocker.listsStatus.collectAsState()
            val state = stringResource(
                when (lists.state) {
                    State.IDLE -> R.string.adblock_state_idle
                    State.LOADING -> R.string.adblock_state_loading
                    State.READY -> R.string.adblock_state_ready
                    State.ERROR -> R.string.adblock_state_error
                    State.WAITING_NETWORK -> R.string.adblock_state_waiting_network
                    State.WAITING_WIFI -> R.string.adblock_state_waiting_wifi
                },
            )
            val count = stringResource(R.string.adblock_lists_count, lists.listsOnDisk, lists.listsTotal)
            val updated = if (lists.lastUpdateMs > 0) formatTime(lists.lastUpdateMs) else stringResource(R.string.adblock_never)
            SettingRow(
                stringResource(R.string.adblock_lists),
                "$state  \u00b7  $count\n${stringResource(R.string.adblock_last_update)}: $updated",
            ) {
                MonoButton(stringResource(R.string.update_action_update), manager.adBlocker::updateListsNow, enabled = !lists.updating)
            }
        }
        SettingsItem.PASSWORDS -> {
            val context = LocalContext.current
            val passkeys = remember { com.voluene.monobrowser.browser.Passkeys.current() }
            val state = stringResource(
                when (passkeys) {
                    com.voluene.monobrowser.browser.PasskeySupport.SUPPORTED -> R.string.login_passkeys_supported
                    com.voluene.monobrowser.browser.PasskeySupport.NEEDS_ANDROID_9 -> R.string.login_passkeys_old_android
                    com.voluene.monobrowser.browser.PasskeySupport.NEEDS_WEBVIEW_UPDATE -> R.string.login_passkeys_old_webview
                },
            )
            SettingRow(
                stringResource(R.string.login_passwords_title),
                stringResource(R.string.login_passwords_hint) + "\n" + state,
                onClick = { com.voluene.monobrowser.browser.openAutofillSettings(context) },
            )
        }
        SettingsItem.PRIVATE_TABS -> SettingRow(stringResource(R.string.settings_section_private), stringResource(R.string.settings2_private_tabs_hint), onClick = { env.open(Page.PrivateTabs) })
        SettingsItem.IDENTITY -> if (manager.identitySupported) {
            SettingRow(
                stringResource(R.string.settings2_identity),
                stringResource(if (settings.siteIsolation) R.string.settings2_identity_on else R.string.settings2_identity_off),
                onClick = { env.open(Page.Identity) },
            )
        }
        SettingsItem.PRIVATE_LOCK -> {
            val context = LocalContext.current
            // Without a screen lock there is nothing to ask for: the switch is off and says why.
            val secure = remember { context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure == true }
            SwitchRow(
                stringResource(R.string.settings_private_lock),
                stringResource(if (secure) R.string.settings_private_lock_hint else R.string.settings_private_lock_no_screen_lock),
                settings.privateLock && secure, secure,
            ) { v -> env.update { it.copy(privateLock = v) } }
            if (secure) {
                SettingRow(
                    stringResource(R.string.settings_private_lock_delay),
                    if (settings.privateLock) privateLockDelayLabel(settings.privateLockDelaySec) else stringResource(R.string.settings_needs_private_lock),
                    enabled = settings.privateLock, onClick = { env.showDialog("privateLockDelay") },
                )
            }
        }
        SettingsItem.PRIVATE_SECURE -> SwitchRow(stringResource(R.string.settings_private_secure), stringResource(R.string.settings_private_secure_hint), settings.privateSecure) { v -> env.update { it.copy(privateSecure = v) } }
        SettingsItem.PRIVATE_CLEAR_SHARED -> if (manager.privateTabsShareData) {
            SwitchRow(stringResource(R.string.settings_private_clear_shared), stringResource(R.string.settings_private_clear_shared_hint), settings.privateClearShared) { v -> env.update { it.copy(privateClearShared = v) } }
        }
        SettingsItem.SITE_ISOLATION -> {
            val supported = manager.identitySupported
            SwitchRow(
                stringResource(R.string.settings_site_isolation),
                stringResource(if (supported) R.string.settings_site_isolation_hint else R.string.settings_site_isolation_unsupported),
                settings.siteIsolation && supported, supported,
            ) { v -> env.update { it.copy(siteIsolation = v) } }
        }
        SettingsItem.IDENTITY_LINKS -> if (manager.identitySupported) {
            val on = settings.siteIsolation
            SettingRow(
                stringResource(R.string.settings_identity_links),
                if (on) stringResource(R.string.settings_identity_links_summary, settings.identityLinks.size) else stringResource(R.string.settings_needs_isolation),
                enabled = on, onClick = { env.open(Page.IdentityLinks) },
            )
        }
        SettingsItem.IDENTITY_KEEP -> if (manager.identitySupported) {
            val on = settings.siteIsolation
            SettingRow(
                stringResource(R.string.settings_identity_keep),
                if (on) identityKeepLabel(settings.identityKeepDays) else stringResource(R.string.settings_needs_isolation),
                enabled = on, onClick = { env.showDialog("identityKeep") },
            )
        }
        SettingsItem.IDENTITY_MAX -> if (manager.identitySupported) {
            val on = settings.siteIsolation
            SettingRow(
                stringResource(R.string.settings_identity_max),
                if (on) stringResource(R.string.settings_identity_count, settings.identityMaxProfiles) else stringResource(R.string.settings_needs_isolation),
                enabled = on, onClick = { env.showDialog("identityMax") },
            )
        }
        SettingsItem.IDENTITY_CLEAR_ALL -> if (manager.identitySupported) {
            val on = settings.siteIsolation
            val profileCount by androidx.compose.runtime.produceState<Int?>(null, manager) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { manager.identityProfileCount() }
            }
            SettingRow(
                stringResource(R.string.settings_identity_clear_all),
                if (on) stringResource(R.string.settings_identity_clear_all_hint, profileCount ?: 0) else stringResource(R.string.settings_needs_isolation),
                enabled = on, onClick = { env.showDialog("identityClearAll") },
            )
        }
        SettingsItem.FINGERPRINT -> {
            val supported = manager.fingerprintSupported
            // Unset follows site isolation; touching the switch makes it an explicit choice.
            val on = (settings.fingerprintRandomization ?: settings.siteIsolation) && supported
            val hint = stringResource(if (supported) R.string.settings_fingerprint_hint else R.string.settings_fingerprint_unsupported)
            val follows = if (supported && settings.fingerprintRandomization == null) {
                stringResource(if (on) R.string.settings2_fingerprint_follows_on else R.string.settings2_fingerprint_follows_off)
            } else null
            SwitchRow(stringResource(R.string.settings_fingerprint), listOfNotNull(follows, hint).joinToString("\n"), on, supported) { v ->
                env.update { it.copy(fingerprintRandomization = v) }
            }
        }
        SettingsItem.FINGERPRINT_EXCEPTIONS -> if (manager.fingerprintSupported) {
            val on = settings.fingerprintRandomization ?: settings.siteIsolation
            SettingRow(
                stringResource(R.string.settings_fingerprint_exceptions),
                if (on) stringResource(R.string.settings_fingerprint_exceptions_count, settings.fingerprintExceptions.size) else stringResource(R.string.settings_needs_fingerprint),
                enabled = on, onClick = { env.open(Page.FingerprintExceptions) },
            )
        }
        SettingsItem.ADBLOCK_CUSTOM -> SettingRow(
            stringResource(R.string.adblock_custom),
            stringResource(R.string.adblock_custom_summary, settings.customFilterLists.size),
            onClick = { env.open(Page.FilterLists) },
        )
        SettingsItem.DATA_SAVER -> SettingRow(
            stringResource(R.string.datasaver_title),
            stringResource(R.string.datasaver_value, names.dataSaver.getValue(settings.dataSaver)),
            onClick = { env.showDialog("dataSaver") },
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
                status.error == com.voluene.monobrowser.sync.SyncError.MASS_DELETION -> stringResource(R.string.sync_deletions_hint, status.heldDeletions)
                status.lastSyncAt > 0 -> stringResource(R.string.sync_last, formatTime(status.lastSyncAt)) +
                    (status.lastWriter.takeIf { it.isNotBlank() }?.let { "  ·  " + stringResource(R.string.sync_written_by, it) } ?: "")
                else -> stringResource(R.string.sync_never)
            }
            SettingRow(stringResource(R.string.sync_now), statusText, enabled = !status.running, onClick = {
                if (status.error == com.voluene.monobrowser.sync.SyncError.MASS_DELETION) env.showSyncDeletions() else manager.sync.sync(force = true)
            })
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
        SettingsItem.UPDATE_CARD -> if (manager.updater.enabled) {
            val updater = manager.updater
            val status by updater.status.collectAsState()
            val release = status.release
            val installable = release != null && status.phase in setOf(UpdatePhase.AVAILABLE, UpdatePhase.FAILED, UpdatePhase.NEEDS_PERMISSION)
            val busy = status.phase == UpdatePhase.CHECKING || status.phase.isBusy
            val latest = release?.version ?: if (status.phase == UpdatePhase.UP_TO_DATE) updater.currentVersionName else stringResource(R.string.update_latest_unknown)
            val lastCheck = if (status.lastCheckMs > 0) formatTime(status.lastCheckMs) else stringResource(R.string.adblock_never)
            val lines = listOf(
                "${stringResource(R.string.update_current)}: ${updater.currentVersionName}",
                "${stringResource(R.string.update_latest)}: $latest",
                "${stringResource(R.string.update_last_check)}: $lastCheck",
                updateStatusText(status),
            )
            SettingRow(stringResource(R.string.settings2_updates), lines.joinToString("\n")) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (installable) {
                        MonoButton(stringResource(R.string.update_action_update), updater::startUpdate, inverted = true)
                        MonoButton(stringResource(R.string.update_action_notes), env.showUpdateNotes)
                    }
                    // Also with a release at hand (a newer one may be out); a check is ignored while waiting for the permission.
                    if (!installable || status.phase != UpdatePhase.NEEDS_PERMISSION) {
                        MonoButton(stringResource(R.string.settings2_check), updater::checkNow, enabled = !busy)
                    }
                }
            }
        }
        SettingsItem.UPDATE_AUTO -> if (manager.updater.enabled) {
            SwitchRow(stringResource(R.string.update_auto), stringResource(R.string.update_auto_hint), settings.autoUpdateCheck) { v -> env.update { it.copy(autoUpdateCheck = v) } }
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
        SettingsItem.LICENSES -> SettingRow(stringResource(R.string.about_licenses), stringResource(R.string.about_licenses_hint), onClick = { env.open(Page.Licenses) })
        SettingsItem.ONBOARDING_AGAIN -> SettingRow(stringResource(R.string.settings2_onboarding), stringResource(R.string.settings2_onboarding_hint), onClick = env.showOnboardingAgain)
    }
}

/** The [hint] of a row, or why it is greyed out while another setting rules it out. */
@Composable
private fun reasonUnless(applies: Boolean, reason: Int, hint: Int): String = stringResource(if (applies) hint else reason)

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

/** "Never" or "%d days" of the tab archive setting. */
@Composable
internal fun archiveAfterLabel(days: Int): String =
    if (days <= 0) stringResource(R.string.archive_never)
    else androidx.compose.ui.res.pluralStringResource(R.plurals.archive_days, days, days)

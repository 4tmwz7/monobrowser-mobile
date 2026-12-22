package com.voluene.monobrowser.ui.settings

import com.voluene.monobrowser.ui.common.handCursor
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import com.voluene.monobrowser.ui.common.sideSafe
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.vector.ImageVector
import com.voluene.monobrowser.settings.SettingsCategory
import com.voluene.monobrowser.settings.SettingsGroup
import com.voluene.monobrowser.settings.SettingsItem
import com.voluene.monobrowser.settings.SettingsLinks
import com.voluene.monobrowser.settings.SettingsTarget
import com.voluene.monobrowser.settings.SettingsSection
import com.voluene.monobrowser.settings.SettingsStructure
import com.voluene.monobrowser.ui.browser.MenuIcons
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.SitePermission
import com.voluene.monobrowser.browser.SitePermissionStore
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.NewTabPage
import com.voluene.monobrowser.settings.SearchEngine
import com.voluene.monobrowser.settings.SettingsCodec
import com.voluene.monobrowser.settings.CustomThemes
import com.voluene.monobrowser.settings.Themes
import com.voluene.monobrowser.ui.theme.MonoShape
import com.voluene.monobrowser.ui.common.ChoiceDialog
import com.voluene.monobrowser.ui.common.ConfirmDialog
import com.voluene.monobrowser.ui.common.HairLine
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoCheckbox
import com.voluene.monobrowser.ui.common.MonoDialog
import com.voluene.monobrowser.ui.common.MonoSwitch
import com.voluene.monobrowser.ui.common.ScreenScaffold
import com.voluene.monobrowser.ui.common.TextInputDialog
import com.voluene.monobrowser.ui.theme.hexColor
import com.voluene.monobrowser.settings.AppPalette
import com.voluene.monobrowser.settings.Palettes
import com.voluene.monobrowser.settings.ColourChoice
import com.voluene.monobrowser.ui.common.ColourSwatch
import com.voluene.monobrowser.ui.common.MoreSwatch
import com.voluene.monobrowser.ui.common.PalettePicker
import com.voluene.monobrowser.ui.common.paletteName
import com.voluene.monobrowser.ui.theme.accent
import com.voluene.monobrowser.ui.theme.themeTokens
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Text typed in the settings search field: rows whose title / description do not match hide themselves. */
internal val LocalSettingsQuery = androidx.compose.runtime.compositionLocalOf { "" }
private val LocalSettingsQueryWords = androidx.compose.runtime.compositionLocalOf<List<String>> { emptyList() }

private fun foldWords(query: String): List<String> =
    if (query.isBlank()) emptyList() else com.voluene.monobrowser.ui.palette.PaletteEngine.fold(query).split(' ').filter { it.isNotBlank() }

/** Every word of [query] must appear in the title, description or keywords (case and accents ignored). Pure. */
internal fun settingMatches(query: String, title: String, subtitle: String?, keywords: String = ""): Boolean =
    settingMatchesWords(foldWords(query), title, subtitle, keywords)

private fun settingMatchesWords(words: List<String>, title: String, subtitle: String?, keywords: String = ""): Boolean {
    if (words.isEmpty()) return true
    val haystack = com.voluene.monobrowser.ui.palette.PaletteEngine.fold("$title ${subtitle.orEmpty()} $keywords")
    return words.all { haystack.contains(it) }
}

/**
 * The settings search drew nothing: every hit hides itself inside its own row, so this is read from what the result list
 * laid out ([sizes] of its items in view; an item without a match has no height). Nothing measured yet is not "nothing". Pure.
 */
internal fun searchFoundNothing(sizes: List<Int>): Boolean = sizes.isNotEmpty() && sizes.all { it == 0 }

internal enum class Page { PrivateTabs, Identity, Theme, ThemeEditor, SiteThemes, Exceptions, Permissions, Licenses, Tips, Gestures, BarLayout, MenuLayout, StartBackground, StartPicker, Userscripts, FilterLists, Backup, Cost, IdentityLinks, FingerprintExceptions, Pairing, SearchShortcuts }

/** Name of the category the row being drawn is listed under; shown on search hits and matched by the search. */
private val LocalSettingsCategoryLabel = androidx.compose.runtime.compositionLocalOf<String?> { null }

/** Search keywords of the item being drawn among the search results. */
private val LocalSettingsKeywords = androidx.compose.runtime.compositionLocalOf { "" }

/** Set among the search results: a tap on a row goes to it, instead of doing what the row does on its own page. */
private val LocalSettingsOpenResult = androidx.compose.runtime.compositionLocalOf<(() -> Unit)?> { null }

/** A row to scroll to and flash. Compared by identity, so asking for the same row again flashes it again. */
private class Highlight(val item: SettingsItem)

/** The page of the row that has one of its own ([SettingsStructure.subPageItems]). */
private fun pageOf(parent: SettingsItem): Page = if (parent == SettingsItem.IDENTITY) Page.Identity else Page.PrivateTabs

/**
 * Settings in two levels: a list of categories ("folders", [SettingsStructure]) with a search over every setting, and the
 * rows of one category on a page pushed over it (sub-pages such as the bar layout are pushed over that). Back goes up one level.
 */
@Composable
fun SettingsScreen(
    manager: TabManager, onOpenUrl: (String) -> Unit, onClose: () -> Unit, onShowOnboarding: () -> Unit,
    target: SettingsTarget? = null,
) {
    val start = remember { target?.let(SettingsLinks::resolve) }
    var category by remember { mutableStateOf(start?.category) }
    var page by remember { mutableStateOf(start?.let { if (it.pairing) Page.Pairing else it.subPage?.let(::pageOf) }) }
    var highlight by remember { mutableStateOf(start?.highlight?.let(::Highlight)) }
    var device by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    // The category of a sub-page reached without its category page (a search hit on a phone): the two-pane layout,
    // e.g. after unfolding, shows it behind the sub-page.
    var paneCategory by remember { mutableStateOf<SettingsCategory?>(null) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var clearDialog by remember { mutableStateOf(false) }
    var clearOnExitDialog by remember { mutableStateOf(false) }
    var syncSetup by remember { mutableStateOf(false) }
    var syncStop by remember { mutableStateOf(false) }
    var syncDeletions by remember { mutableStateOf(false) }
    var updateNotes by remember { mutableStateOf(false) }
    var onboardingAgain by remember { mutableStateOf(false) }
    val settings by manager.settings.collectAsState()
    val env = SettingsEnv(
        manager, settings, onOpenUrl,
        open = { page = it },
        showDialog = { dialog = it },
        showClearData = { clearDialog = true },
        showClearOnExit = { clearOnExitDialog = true },
        showSyncSetup = { syncSetup = true },
        showSyncStop = { syncStop = true },
        showSyncDeletions = { syncDeletions = true },
        showUpdateNotes = { updateNotes = true },
        showOnboardingAgain = { onboardingAgain = true },
        showDevice = { device = it },
        names = rememberSettingsNames(),
    )
    // The colour editor goes back to the theme list and the linked sites to the identity page, every other sub-page to
    // its category.
    val back = {
        highlight = null
        page = when (page) {
            Page.ThemeEditor -> Page.Theme
            Page.IdentityLinks -> Page.Identity
            else -> null
        }
    }
    val window = com.voluene.monobrowser.ui.common.rememberWindowClass()
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    // A category picked from the list, or left again: nothing is waiting to be pointed at.
    fun show(shown: SettingsCategory?) {
        category = shown
        paneCategory = null
        highlight = null
    }
    // A search hit: the row's own page, over the results (which keep their query). A sub-page row goes straight to the
    // sub-page on a phone, so that one step back returns to the results.
    fun openResult(item: SettingsItem) {
        val destination = SettingsLinks.resolve(SettingsTarget.of(item))
        focus.clearFocus()
        highlight = Highlight(item)
        page = destination.subPage?.let(::pageOf)
        paneCategory = destination.category
        category = destination.category.takeIf { destination.subPage == null || window.twoPaneSettings }
    }
    val shownHighlight: () -> Unit = { highlight = null }
    if (window.twoPaneSettings) {
        // Tablets, unfolded landscape, DeX: the category list beside the open category (the first one at the start);
        // sub-pages are pushed over the detail pane only.
        val scheme = MaterialTheme.colorScheme
        val shownCategory = category ?: paneCategory ?: SettingsStructure.categories.first()
        // Each pane keeps clear of the cutout / side navigation bar on its own outer edge only: the list takes the
        // start side, the detail the end side (siblings do not consume each other's insets).
        val side = WindowInsets.sideSafe
        Row(Modifier.fillMaxSize().background(scheme.background)) {
            Box(Modifier.width(TWO_PANE_LIST_DP.dp).fillMaxHeight().consumeWindowInsets(side.only(WindowInsetsSides.End))) {
                // Another category replaces whatever sub-page was open over the detail pane.
                CategoriesPage(env, query, { query = it }, onClose, open = { show(it); page = null }, openResult = ::openResult, selected = shownCategory)
            }
            Box(Modifier.fillMaxHeight().width(1.dp).background(scheme.outline))
            Box(Modifier.weight(1f).fillMaxHeight().consumeWindowInsets(side.only(WindowInsetsSides.Start))) {
                androidx.compose.runtime.key(shownCategory) { CategoryPage(shownCategory, env, highlight, shownHighlight, showClose = false) {} }
                com.voluene.monobrowser.ui.common.PushedPage(page, onBack = back) { shown -> SettingsSubPage(shown, env, highlight, shownHighlight, back) { page = it } }
            }
        }
    } else {
        // The category list stays underneath, so a predictive back gesture on a category reveals it.
        CategoriesPage(env, query, { query = it }, onClose, open = { show(it) }, openResult = ::openResult)
        // Pages slide in from the side and back out (also after a predictive back gesture); a sub-page takes the back
        // gesture from the category page below it.
        com.voluene.monobrowser.ui.common.PushedPage(category, onBack = { show(null) }, backEnabled = page == null) { shown ->
            CategoryPage(shown, env, highlight, shownHighlight) { show(null) }
        }
        com.voluene.monobrowser.ui.common.PushedPage(page, onBack = back) { shown -> SettingsSubPage(shown, env, highlight, shownHighlight, back) { page = it } }
    }
    // Dialogs are drawn last: over every page. `currentDialog` reads the LIVE dialog key: ChoiceDialog runs its
    // selection and its dismissal in one handler, so a chain (engine -> custom address, new tab -> homepage)
    // would otherwise see the key captured at composition time and close the dialog it just opened.
    SettingsDialogs(env, dialog, { dialog }, { dialog = null })
    if (clearDialog) ClearDataDialog(manager) { clearDialog = false }
    if (clearOnExitDialog) ClearOnExitDialog(manager) { clearOnExitDialog = false }
    if (syncSetup) SyncSetupDialog(manager) { syncSetup = false }
    device?.let { DeviceDialogs(manager.handoff, it) { device = null } }
    if (updateNotes) {
        val status by manager.updater.status.collectAsState()
        val release = status.release
        if (release != null) {
            com.voluene.monobrowser.ui.update.UpdateNotesSheet(manager.updater, release, onOpenUrl, onDismiss = { updateNotes = false })
        } else {
            // Gone while open: the sheet must not come back by itself with the next release.
            LaunchedEffect(Unit) { updateNotes = false }
        }
    }
    if (onboardingAgain) {
        ConfirmDialog(
            stringResource(R.string.settings2_onboarding), stringResource(R.string.settings2_onboarding_message),
            stringResource(R.string.settings2_onboarding_confirm), onConfirm = onShowOnboarding, onDismiss = { onboardingAgain = false },
        )
    }
    if (syncStop) {
        ConfirmDialog(
            stringResource(R.string.sync_stop), stringResource(R.string.sync_stop_message), stringResource(R.string.sync_stop_confirm),
            onConfirm = manager::stopSync, onDismiss = { syncStop = false },
        )
    }
    if (syncDeletions) {
        val status by manager.sync.status.collectAsState()
        val close = { syncDeletions = false }
        com.voluene.monobrowser.ui.common.MonoDialog(close) {
            Text(stringResource(R.string.sync_deletions_title), color = MaterialTheme.colorScheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.sync_deletions_message, status.heldDeletions), color = MaterialTheme.colorScheme.onBackground)
            MonoButton(stringResource(R.string.sync_deletions_restore), { manager.sync.resolveMassDeletion(delete = false); close() }, Modifier.fillMaxWidth(), inverted = true)
            MonoButton(stringResource(R.string.sync_deletions_delete), { manager.sync.resolveMassDeletion(delete = true); close() }, Modifier.fillMaxWidth())
            MonoButton(stringResource(R.string.dialog_cancel), close, Modifier.fillMaxWidth())
        }
    }
}

/** Width of the category list in the two-pane settings. */
private const val TWO_PANE_LIST_DP = 360

/** A sub-page of a setting (theme list, bar layout, ...). */
@Composable
private fun SettingsSubPage(shown: Page, env: SettingsEnv, highlight: Highlight?, onHighlighted: () -> Unit, back: () -> Unit, open: (Page) -> Unit) {
        val manager = env.manager
        when (shown) {
            Page.PrivateTabs -> ItemsSubPage(SettingsItem.PRIVATE_TABS, R.string.settings_section_private, env, highlight, onHighlighted, back)
            Page.Identity -> ItemsSubPage(SettingsItem.IDENTITY, R.string.settings2_identity, env, highlight, onHighlighted, back)
            Page.Theme -> ThemePage(manager, back, open)
            Page.ThemeEditor -> ThemeEditorPage(manager, back)
            Page.SiteThemes -> SiteThemesPage(manager, back)
            Page.Exceptions -> ExceptionsPage(manager, back)
            Page.Permissions -> PermissionsPage(manager, back)
            Page.Licenses -> LicensesPage(back)
            Page.Gestures -> GesturesPage(manager, back)
            Page.BarLayout -> BarLayoutPage(manager, back)
            Page.MenuLayout -> MenuLayoutPage(manager, back)
            Page.StartBackground -> StartBackgroundPage(manager, back)
            Page.StartPicker -> {
                val data by manager.bookmarks.collectAsState()
                com.voluene.monobrowser.ui.start.StartBookmarksPicker(data, manager::editBookmarks, back)
            }
            Page.Userscripts -> UserscriptsPage(manager, back)
            Page.FilterLists -> FilterListsPage(manager, back)
            Page.IdentityLinks -> IdentityLinksPage(manager, back)
            Page.FingerprintExceptions -> FingerprintExceptionsPage(manager, back)
            Page.Backup -> BackupPage(manager, back)
            Page.Pairing -> PairingPage(manager, back)
            Page.SearchShortcuts -> SearchShortcutsPage(manager, back)
            Page.Cost -> SubPage(stringResource(R.string.cost_title), back) { com.voluene.monobrowser.ui.cost.PageCostBody(manager) }
            Page.Tips -> SubPage(stringResource(R.string.tips_title), back) {
                val current by manager.settings.collectAsState()
                com.voluene.monobrowser.ui.onboarding.GestureTips(Modifier.padding(20.dp), current)
            }
        }
}

/** The sub-page of the row [parent]: the items listed for it in [SettingsStructure]. */
@Composable
private fun ItemsSubPage(parent: SettingsItem, title: Int, env: SettingsEnv, highlight: Highlight?, onHighlighted: () -> Unit, back: () -> Unit) {
    val scroll = rememberScrollState()
    SubPage(stringResource(title), back, scroll = scroll) {
        SettingsStructure.subPageItems(parent).forEach { LinkedItem(it, env, highlight, scroll, onHighlighted) }
    }
}

/** How long the flash on a row a search hit (or a link) leads to takes to fade out. */
private const val HIGHLIGHT_MS = 1500

/** An item on a page: when it is the one in [highlight], the page scrolls to it and the row flashes once. */
@Composable
private fun LinkedItem(item: SettingsItem, env: SettingsEnv, highlight: Highlight?, scroll: ScrollState, onHighlighted: () -> Unit) {
    val flash = remember { Animatable(0f) }
    var top by remember { mutableStateOf<Int?>(null) }
    val ink = MaterialTheme.colorScheme.onBackground
    val margin = with(LocalDensity.current) { 48.dp.roundToPx() }
    Column(
        Modifier.fillMaxWidth().onGloballyPositioned { top = it.positionInParent().y.toInt() }
            .drawBehind { if (flash.value > 0f) drawRect(ink.copy(alpha = flash.value)) },
    ) { SettingItem(item, env) }
    val wanted = highlight?.takeIf { it.item == item }
    LaunchedEffect(wanted) {
        // An earlier flash may have been cancelled half-way: the row must not stay tinted.
        flash.snapTo(0f)
        if (wanted == null) return@LaunchedEffect
        val y = snapshotFlow { top }.filterNotNull().first()
        scroll.animateScrollTo((y - margin).coerceAtLeast(0))
        flash.snapTo(0.2f)
        flash.animateTo(0f, tween(HIGHLIGHT_MS))
        onHighlighted()
    }
}

// ---- building blocks ----

@Composable
internal fun Section(title: String) {
    if (LocalSettingsQuery.current.isNotBlank()) return // results are a flat list
    val scheme = MaterialTheme.colorScheme
    Text(
        title.uppercase(), color = scheme.onBackground, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
        modifier = Modifier.fillMaxWidth().background(scheme.surfaceVariant).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** The name of what the colours come from: the palette, the ready-made theme, or "Custom". */
@Composable
internal fun colourName(choice: ColourChoice): String = when (choice) {
    is ColourChoice.Palette -> stringResource(paletteName(choice.palette))
    is ColourChoice.Ready -> choice.preset.name
    is ColourChoice.Custom -> stringResource(R.string.settings_theme_custom)
}

/**
 * The colours, one control: the palettes of the default theme, the other theme in use (if any) and the way to all
 * themes. Found by the search under its title and the palettes' names.
 */
@Composable
internal fun ColoursRow(settings: AppSettings, onSelect: (AppPalette) -> Unit, onThemes: () -> Unit) {
    val title = stringResource(R.string.settings2_colours)
    val sdk = android.os.Build.VERSION.SDK_INT
    val choice = ColourChoice.of(settings, sdk)
    val name = colourName(choice)
    val names = Palettes.available(sdk).map { stringResource(paletteName(it)) }
    // Among the search results: a plain row that leads here (found by the palettes' names too).
    if (LocalSettingsOpenResult.current != null) {
        val keywords = LocalSettingsKeywords.current + " " + names.joinToString(" ")
        androidx.compose.runtime.CompositionLocalProvider(LocalSettingsKeywords provides keywords) { SettingRow(title, name) }
        return
    }
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, color = scheme.onBackground, fontSize = 16.sp)
        PalettePicker((choice as? ColourChoice.Palette)?.palette, settings.themeMode, onSelect, Modifier.padding(top = 10.dp)) {
            when (choice) {
                is ColourChoice.Palette -> {}
                is ColourChoice.Ready -> ColourSwatch(name, true, choice.preset.tokens.accent, choice.preset.tokens.bg, onThemes)
                is ColourChoice.Custom -> ColourSwatch(name, true, choice.colours.accent, choice.colours.bg, onThemes)
            }
            MoreSwatch(stringResource(R.string.settings2_more_themes), onThemes)
        }
    }
    HairLine()
}

@Composable
internal fun SettingRow(
    title: String, subtitle: String? = null, enabled: Boolean = true, onClick: (() -> Unit)? = null,
    below: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
) {
    val query = LocalSettingsQuery.current
    val words = LocalSettingsQueryWords.current
    val category = LocalSettingsCategoryLabel.current
    val keywords = LocalSettingsKeywords.current
    val openResult = LocalSettingsOpenResult.current
    // The category name is searchable too ("sync", "privacy" list that category's rows).
    if (words.isNotEmpty() && !settingMatchesWords(words, title, listOfNotNull(subtitle, category).joinToString(" "), keywords)) return
    val scheme = MaterialTheme.colorScheme
    // A search hit leads to its row, also a greyed one; its switch or button stays on the row's page.
    val click = openResult ?: onClick.takeIf { enabled }
    Row(
        Modifier.fillMaxWidth().then(if (click != null) Modifier.clickable(onClick = click).handCursor() else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            // A search hit says where it lives.
            if (query.isNotBlank() && category != null) {
                Text(category.uppercase(), color = scheme.onBackground.copy(alpha = 0.55f), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(bottom = 2.dp))
            }
            Text(title, color = scheme.onBackground.copy(alpha = if (enabled) 1f else 0.4f), fontSize = 16.sp)
            if (subtitle != null) {
                Text(subtitle, color = scheme.onBackground.copy(alpha = if (enabled) 0.65f else 0.35f), fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
        if (trailing != null && openResult == null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
    // A control under the row (a slider), above its hairline; not in search results, which only lead to the row.
    if (below != null && openResult == null) below()
    HairLine()
}

@Composable
internal fun SwitchRow(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    SettingRow(title, subtitle, enabled, onClick = { onChange(!checked) }) { MonoSwitch(checked, onChange, enabled = enabled) }

/**
 * A row with a 0..100 % slider under it; the value is stored once the finger lets go ([onChange]). In search results
 * only the row is listed (it leads to its page, where the slider is); [SettingRow] filters it like any row.
 */
@Composable
internal fun PercentSliderRow(title: String, subtitle: String?, value: Int, enabled: Boolean = true, onChange: (Int) -> Unit) {
    var live by remember(value) { mutableIntStateOf(value) }
    val searching = LocalSettingsQuery.current.isNotBlank()
    SettingRow(
        title, subtitle,
        below = if (searching) null else {
            {
                com.voluene.monobrowser.ui.common.MonoSlider(
                    live, { live = it }, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp), enabled = enabled,
                    onChangeFinished = { if (live != value) onChange(live) },
                )
            }
        },
    ) {
        Text(
            stringResource(R.string.settings_percent, live), color = MaterialTheme.colorScheme.onBackground,
            fontSize = 15.sp, fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
internal fun SubPage(title: String, onBack: () -> Unit, showClose: Boolean = true, scroll: ScrollState = rememberScrollState(), content: @Composable () -> Unit) {
    ScreenScaffold(title, onBack, showClose = showClose) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).navigationBarsPadding()) { content() }
    }
}

internal fun formatTime(ms: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))

// ---- categories ----

@Composable
private fun categoryTitle(category: SettingsCategory): String = stringResource(
    when (category) {
        SettingsCategory.GENERAL -> R.string.settings_cat_general
        SettingsCategory.APPEARANCE -> R.string.settings_cat_appearance
        SettingsCategory.BAR_GESTURES -> R.string.settings_cat_bar
        SettingsCategory.ADBLOCK -> R.string.settings_cat_adblock
        SettingsCategory.PRIVACY -> R.string.settings_cat_privacy
        SettingsCategory.PAGES -> R.string.settings_cat_pages
        SettingsCategory.PERFORMANCE -> R.string.settings_cat_performance
        SettingsCategory.AI -> R.string.settings_cat_ai
        SettingsCategory.SYNC -> R.string.settings_cat_sync
        SettingsCategory.DEVICES -> R.string.settings_cat_devices
        SettingsCategory.ABOUT -> R.string.settings_cat_about
    },
)

@Composable
private fun categorySummary(category: SettingsCategory): String = stringResource(
    when (category) {
        SettingsCategory.GENERAL -> R.string.settings_cat_general_hint
        SettingsCategory.APPEARANCE -> R.string.settings_cat_appearance_hint
        SettingsCategory.BAR_GESTURES -> R.string.settings_cat_bar_hint
        SettingsCategory.ADBLOCK -> R.string.settings_cat_adblock_hint
        SettingsCategory.PRIVACY -> R.string.settings_cat_privacy_hint
        SettingsCategory.PAGES -> R.string.settings_cat_pages_hint
        SettingsCategory.PERFORMANCE -> R.string.settings_cat_performance_hint
        SettingsCategory.AI -> R.string.settings_cat_ai_hint
        SettingsCategory.SYNC -> R.string.settings_cat_sync_hint
        SettingsCategory.DEVICES -> R.string.settings_cat_devices_hint
        SettingsCategory.ABOUT -> R.string.settings_cat_about_hint
    },
)

private fun categoryIcon(category: SettingsCategory): ImageVector = when (category) {
    SettingsCategory.GENERAL -> Icons.Filled.Settings
    SettingsCategory.APPEARANCE -> MenuIcons.Contrast
    SettingsCategory.BAR_GESTURES -> MenuIcons.Tabs
    SettingsCategory.ADBLOCK -> MenuIcons.Shield
    SettingsCategory.PRIVACY -> Icons.Filled.Lock
    SettingsCategory.PAGES -> MenuIcons.Article
    SettingsCategory.PERFORMANCE -> MenuIcons.Speed
    SettingsCategory.AI -> MenuIcons.Sparkle
    SettingsCategory.SYNC -> Icons.Filled.Refresh
    SettingsCategory.DEVICES -> MenuIcons.Desktop
    SettingsCategory.ABOUT -> Icons.Filled.Info
}

private fun groupTitle(group: SettingsGroup): Int = when (group) {
    SettingsGroup.BASIC -> R.string.settings_group_basic
    SettingsGroup.PROTECTION -> R.string.settings_group_protection
    SettingsGroup.BROWSING -> R.string.settings_group_browsing
    SettingsGroup.MORE -> R.string.settings_group_more
}

private fun sectionTitle(section: SettingsSection): Int = when (section) {
    SettingsSection.SEARCH -> R.string.settings_section_search
    SettingsSection.STARTUP -> R.string.settings_section_startup
    SettingsSection.TABS -> R.string.archive_settings_section
    SettingsSection.NEW_TAB -> R.string.settings_section_newtab
    SettingsSection.BAR -> R.string.settings_section_bar
    SettingsSection.GESTURES -> R.string.settings_section_gestures
    SettingsSection.FILTER_LISTS -> R.string.adblock_lists
    SettingsSection.WEBSITES -> R.string.settings_section_websites
    SettingsSection.DATA -> R.string.settings_section_data
    SettingsSection.ISOLATION -> R.string.settings_section_isolation
    SettingsSection.DISPLAY -> R.string.settings_section_display
    SettingsSection.READER -> R.string.menu_reader
    SettingsSection.LINKS -> R.string.settings_section_links
    SettingsSection.VIDEO -> R.string.settings_section_video
    SettingsSection.SCRIPTS -> R.string.settings_section_scripts
    SettingsSection.DATA_SAVING -> R.string.settings_section_data_saving
}

/**
 * First level: the search field and the category list. While something is typed, the list gives way to the matching
 * rows of EVERY category (each hit names its category; categories whose name matches are offered first).
 */
@Composable
private fun CategoriesPage(
    env: SettingsEnv, query: String, onQuery: (String) -> Unit, onClose: () -> Unit, open: (SettingsCategory) -> Unit,
    openResult: (SettingsItem) -> Unit, selected: SettingsCategory? = null,
) {
    val scheme = MaterialTheme.colorScheme
    ScreenScaffold(stringResource(R.string.settings_title), onClose) {
        com.voluene.monobrowser.ui.common.MonoTextField(
            query, onQuery, stringResource(R.string.settings_search),
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        if (query.isBlank()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                SettingsStructure.groups.forEach { (group, categories) ->
                    Section(stringResource(groupTitle(group)))
                    categories.forEach { category ->
                        CategoryRow(categoryTitle(category), categorySummary(category), categoryIcon(category), selected = category == selected) { open(category) }
                    }
                }
            }
        } else {
            val words = remember(query) { foldWords(query) }
            val allItems = remember {
                SettingsStructure.categories.flatMap { cat -> SettingsStructure.items(cat).map { cat to it } }
            }
            val categoryTitles = SettingsStructure.categories.associateWith { categoryTitle(it) }
            // A row on a sub-page is listed under both names: "Privacy & security > Private tabs".
            val privateTabs = stringResource(R.string.settings_section_private)
            val identity = stringResource(R.string.settings2_identity)
            val resources = LocalContext.current.resources
            val configuration = androidx.compose.ui.platform.LocalConfiguration.current
            val keywords = remember(resources, configuration) { SettingsItem.entries.associateWith { resources.getString(settingsKeywords(it)) } }
            val matchingCategories = remember(words, categoryTitles) {
                SettingsStructure.categories.filter { settingMatchesWords(words, categoryTitles.getValue(it), null) }
            }
            val results = androidx.compose.foundation.lazy.rememberLazyListState()
            val nothing by remember(results) {
                androidx.compose.runtime.derivedStateOf { searchFoundNothing(results.layoutInfo.visibleItemsInfo.map { it.size }) }
            }
            // Above the list, not in it: a row of its own would count as a result.
            if (nothing) {
                Text(
                    stringResource(R.string.search_settings_no_results, query.trim()), color = scheme.onBackground.copy(alpha = 0.7f),
                    fontSize = 14.sp, modifier = Modifier.fillMaxWidth().padding(16.dp),
                )
            }
            androidx.compose.runtime.CompositionLocalProvider(LocalSettingsQuery provides query, LocalSettingsQueryWords provides words) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(), state = results) {
                    items(matchingCategories, key = { "cat:${it.name}" }) { category ->
                        Column {
                            CategoryRow(categoryTitles.getValue(category), categorySummary(category), categoryIcon(category)) { open(category) }
                        }
                    }
                    items(allItems, key = { (cat, item) -> "item:${cat.name}:${item.name}" }) { (category, item) ->
                        val subPage = when (SettingsStructure.parentOf(item)) {
                            SettingsItem.PRIVATE_TABS -> privateTabs
                            SettingsItem.IDENTITY -> identity
                            else -> null
                        }
                        androidx.compose.runtime.CompositionLocalProvider(
                            LocalSettingsCategoryLabel provides listOfNotNull(categoryTitles.getValue(category), subPage).joinToString("  \u203a  "),
                            LocalSettingsKeywords provides keywords.getValue(item),
                            LocalSettingsOpenResult provides { openResult(item) },
                        ) {
                            Column { SettingItem(item, env) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryRow(title: String, summary: String, icon: ImageVector, selected: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().then(if (selected) Modifier.background(scheme.surfaceVariant) else Modifier)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = scheme.onBackground, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(title, color = scheme.onBackground, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            // One line: the row stays the same height whatever the language; the summaries are kept short enough.
            Text(summary, color = scheme.onBackground.copy(alpha = 0.65f), fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = scheme.onBackground.copy(alpha = 0.6f), modifier = Modifier.padding(start = 8.dp).size(22.dp))
    }
    HairLine()
}

/** Second level: the rows of one category. */
@Composable
private fun CategoryPage(
    category: SettingsCategory, env: SettingsEnv, highlight: Highlight?, onHighlighted: () -> Unit, showClose: Boolean = true, onBack: () -> Unit,
) {
    val scroll = rememberScrollState()
    SubPage(categoryTitle(category), onBack, showClose, scroll) {
        SettingsStructure.blocks(category).forEach { block ->
            block.section?.let { Section(stringResource(sectionTitle(it))) }
            block.items.forEach { LinkedItem(it, env, highlight, scroll, onHighlighted) }
        }
    }
}

// ---- dialogs of the rows ----

@Composable
private fun SettingsDialogs(env: SettingsEnv, dialog: String?, currentDialog: () -> String?, dismiss: () -> Unit) {
    val settings = env.settings
    val names = env.names
    fun update(transform: (AppSettings) -> AppSettings) = env.update(transform)
    when (dialog) {
        "engine" -> ChoiceDialog(stringResource(R.string.settings_search_engine), names.engines.toList(), settings.searchEngine, { choice ->
            update { it.copy(searchEngine = choice) }
            // Custom needs an address first.
            if (choice == SearchEngine.CUSTOM) env.showDialog("customUrl")
        }, { if (currentDialog() == "engine") dismiss() })
        "startup" -> ChoiceDialog(stringResource(R.string.settings_startup), names.startup.toList(), settings.startupMode, { c -> update { it.copy(startupMode = c) } }, dismiss)
        "newtab" -> ChoiceDialog(stringResource(R.string.settings_newtab_page), names.newTab.toList(), settings.newTabPage, { c ->
            update { it.copy(newTabPage = c) }
            if (c == NewTabPage.HOMEPAGE && settings.homepageUrl.isEmpty()) env.showDialog("homepage")
        }, { if (currentDialog() == "newtab") dismiss() })
        "archiveTabs" -> ChoiceDialog(
            stringResource(R.string.archive_after),
            AppSettings.ARCHIVE_TAB_DAYS.map { it to archiveAfterLabel(it) }, settings.archiveTabsAfterDays,
            { c -> update { it.copy(archiveTabsAfterDays = c) } }, dismiss,
        )
        "language" -> ChoiceDialog(stringResource(R.string.settings_language), names.languages.toList(), settings.language, { c -> update { it.copy(language = c) } }, dismiss)
        "toolbar" -> ChoiceDialog(stringResource(R.string.settings_toolbar), names.toolbar.toList(), settings.toolbarPosition, { c -> update { it.copy(toolbarPosition = c) } }, dismiss)
        "tabBar" -> ChoiceDialog(stringResource(R.string.settings_tabbar), names.tabBars.toList(), settings.tabBar, { c -> update { it.copy(tabBar = c) } }, dismiss)
        "tabSidebarStyle" -> ChoiceDialog(stringResource(R.string.settings_tabprev_style), names.tabSidebarStyles.toList(), settings.tabSidebarStyle, { c -> update { it.copy(tabSidebarStyle = c) } }, dismiss)
        "dataSaver" -> ChoiceDialog(stringResource(R.string.datasaver_title), names.dataSaver.toList(), settings.dataSaver, { c -> update { it.copy(dataSaver = c) } }, dismiss)
        "linkLongPress" -> ChoiceDialog(stringResource(R.string.settings_link_longpress), names.links.toList(), settings.linkLongPress, { c -> update { it.copy(linkLongPress = c) } }, dismiss)
        "textSize" -> com.voluene.monobrowser.ui.browser.TextSizeDialog(
            zoom = settings.textZoom,
            onChange = { zoom -> update { it.copy(textZoom = zoom) } },
            onDismiss = dismiss,
        )
        "privateLockDelay" -> ChoiceDialog(
            stringResource(R.string.settings_private_lock_delay),
            AppSettings.PRIVATE_LOCK_DELAYS.map { it to privateLockDelayLabel(it) }, settings.privateLockDelaySec,
            { c -> update { it.copy(privateLockDelaySec = c) } }, dismiss,
        )
        "identityKeep" -> ChoiceDialog(
            stringResource(R.string.settings_identity_keep),
            AppSettings.IDENTITY_KEEP_DAYS.map { it to identityKeepLabel(it) }, settings.identityKeepDays,
            { c -> update { it.copy(identityKeepDays = c) } }, dismiss,
        )
        "identityMax" -> ChoiceDialog(
            stringResource(R.string.settings_identity_max),
            AppSettings.IDENTITY_MAX_PROFILES.map { it to stringResource(R.string.settings_identity_count, it) }, settings.identityMaxProfiles,
            { c -> update { it.copy(identityMaxProfiles = c) } }, dismiss,
        )
        "identityClearAll" -> {
            val count by androidx.compose.runtime.produceState<Int?>(null, env.manager) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { env.manager.identityProfileCount() }
            }
            ConfirmDialog(
                stringResource(R.string.settings_identity_clear_all), stringResource(R.string.settings_identity_clear_all_hint, count ?: 0),
                stringResource(R.string.settings_remove), { env.manager.clearAllIdentities() }, dismiss,
            )
        }
        "uiStyle" -> ChoiceDialog(stringResource(R.string.settings_ui_style), names.uiStyles.toList(), settings.uiStyle, { c -> update { it.copy(uiStyle = c) } }, dismiss)
        "barStyle" -> ChoiceDialog(stringResource(R.string.settings_bar_style), names.barStyles.toList(), settings.barStyle, { c -> update { it.copy(barStyle = c) } }, dismiss)
        "mode" -> ChoiceDialog(stringResource(R.string.settings_mode), names.modes.toList(), settings.themeMode, { c -> update { it.copy(themeMode = c) } }, dismiss)
        "pageMode" -> ChoiceDialog(stringResource(R.string.settings_page_theme), names.modes.toList(), settings.pageThemeMode, { c -> update { it.copy(pageThemeMode = c) } }, dismiss)
        "customUrl" -> TextInputDialog(
            stringResource(R.string.settings_custom_url), settings.customSearchUrl.takeIf { settings.searchEngine == SearchEngine.CUSTOM }.orEmpty(),
            stringResource(R.string.settings_custom_url_hint), stringResource(R.string.dialog_ok),
            { v -> update { it.copy(customSearchUrl = v.trim(), searchEngine = SearchEngine.CUSTOM) } }, dismiss,
            validate = SettingsCodec::isValidSearchUrl, keyboardType = KeyboardType.Uri,
        )
        "deviceName" -> DeviceNameDialog(env.manager.handoff, dismiss)
        "homepage" -> TextInputDialog(
            stringResource(R.string.settings_homepage_url), settings.homepageUrl, stringResource(R.string.settings_homepage_hint),
            stringResource(R.string.dialog_ok),
            { v -> update { it.copy(homepageUrl = v.trim(), newTabPage = NewTabPage.HOMEPAGE) } }, dismiss,
            validate = SettingsCodec::isValidHomepage, keyboardType = KeyboardType.Uri,
        )
    }
}

@Composable
private fun SyncSetupDialog(manager: TabManager, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    MonoDialog(onDismiss) {
        Text(stringResource(R.string.sync_setup), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.sync_setup_text), color = scheme.onBackground, fontSize = 14.sp, lineHeight = 20.sp)
        MonoButton(stringResource(R.string.sync_create), {
            onDismiss()
            manager.host?.createDocument("monobrowser-sync.json", "application/json") { uri -> uri?.let(manager::useSyncFile) }
        }, Modifier.fillMaxWidth(), inverted = true)
        MonoButton(stringResource(R.string.sync_choose), {
            onDismiss()
            manager.host?.openDocument(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*")) { uri -> uri?.let(manager::useSyncFile) }
        }, Modifier.fillMaxWidth())
        Text(stringResource(R.string.sync_desktop_hint), color = scheme.onBackground.copy(alpha = 0.65f), fontSize = 12.sp, lineHeight = 17.sp)
    }
}

// ---- clear browsing data ----

@Composable
private fun ClearDataDialog(manager: TabManager, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var history by remember { mutableStateOf(true) }
    var cookies by remember { mutableStateOf(true) }
    var cache by remember { mutableStateOf(true) }
    var storage by remember { mutableStateOf(true) }
    MonoDialog(onDismiss) {
        Text(stringResource(R.string.settings_clear_data), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        MonoCheckbox(history, stringResource(R.string.clear_history), { history = it })
        MonoCheckbox(cookies, stringResource(R.string.clear_cookies), { cookies = it })
        MonoCheckbox(cache, stringResource(R.string.clear_cache), { cache = it })
        MonoCheckbox(storage, stringResource(R.string.clear_storage), { storage = it })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.dialog_cancel), onDismiss, Modifier.weight(1f))
            MonoButton(
                stringResource(R.string.clear_confirm),
                { manager.clearBrowsingData(history, cookies, cache, storage); onDismiss() },
                Modifier.weight(1f), inverted = true, enabled = history || cookies || cache || storage,
            )
        }
    }
}

// ---- theme page ----

@Composable
private fun ThemePage(manager: TabManager, onBack: () -> Unit, open: (Page) -> Unit) {
    val settings by manager.settings.collectAsState()
    val scheme = MaterialTheme.colorScheme
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    SubPage(stringResource(R.string.settings_theme), onBack) {
        Text(stringResource(R.string.settings_theme_hint), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.padding(16.dp))
        val context = androidx.compose.ui.platform.LocalContext.current
        Themes.PRESETS.forEach { preset ->
            ThemeRow(preset.name, preset, settings.themeId == preset.id) { manager.updateSettings { it.copy(themeId = preset.id) } }
        }
        // Custom: starts from the colours of the theme in use (or the custom colours saved earlier) and opens the editor.
        val custom = settings.customTheme ?: CustomThemes.fromTokens(themeTokens(context, settings, systemDark))
        ThemeRow(
            stringResource(R.string.settings_theme_custom), null, settings.themeId == CustomThemes.ID,
            swatch = listOf(custom.bg, custom.fg, custom.accent, custom.danger), detail = stringResource(R.string.settings_theme_custom_hint),
        ) {
            manager.updateSettings { s ->
                s.copy(themeId = CustomThemes.ID, customTheme = s.customTheme ?: CustomThemes.fromTokens(themeTokens(context, s, systemDark)))
            }
            open(Page.ThemeEditor)
        }
    }
}

@Composable
private fun ThemeRow(
    name: String, preset: com.voluene.monobrowser.settings.ThemePreset?, selected: Boolean,
    swatch: List<String>? = null, detail: String? = null, onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp).border(2.dp, scheme.outline, MonoShape.small).padding(3.dp)) {
            if (selected) Box(Modifier.fillMaxSize().background(accent.fill))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(name, color = scheme.onBackground, fontSize = 16.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
            if (detail != null) Text(detail, color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 12.sp)
        }
        // Swatch: background / text / accent / danger as flat squares.
        val colors = swatch ?: preset?.tokens?.let { listOf(it.bg, it.fg, it.accent, it.danger) } ?: listOf("#ffffff", "#000000", "#999999", "#333333")
        Row(Modifier.clip(MonoShape.small).border(1.dp, scheme.outline, MonoShape.small)) {
            colors.forEach { Box(Modifier.size(20.dp).background(hexColor(it))) }
        }
    }
    HairLine()
}

// ---- per-site page themes ----

@Composable
private fun SiteThemesPage(manager: TabManager, onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val sites by manager.siteThemes.state.collectAsState()
    SubPage(stringResource(R.string.settings_site_themes), onBack) {
        Text(stringResource(R.string.settings_site_themes_hint), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.padding(16.dp))
        if (sites.isEmpty()) {
            Text(stringResource(R.string.settings_site_themes_empty), color = scheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.padding(16.dp))
        }
        sites.forEach { (host, theme) ->
            SettingRow(host, stringResource(if (theme == com.voluene.monobrowser.settings.SiteTheme.DARK) R.string.page_theme_dark else R.string.page_theme_light), onClick = null) {
                MonoButton(stringResource(R.string.settings_remove), { manager.siteThemes.set(host, null) })
            }
        }
    }
}

// ---- adblock exceptions ----

@Composable
private fun ExceptionsPage(manager: TabManager, onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val hosts by manager.adBlocker.exceptions.hostsFlow.collectAsState()
    var adding by remember { mutableStateOf(false) }
    SubPage(stringResource(R.string.settings_exceptions), onBack) {
        Text(stringResource(R.string.settings_exceptions_hint), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.padding(16.dp))
        MonoButton(stringResource(R.string.settings_exceptions_add), { adding = true }, Modifier.padding(horizontal = 16.dp).fillMaxWidth())
        Box(Modifier.height(12.dp))
        if (hosts.isEmpty()) {
            Text(stringResource(R.string.settings_exceptions_empty), color = scheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.padding(16.dp))
        }
        hosts.forEach { host ->
            SettingRow(host, onClick = null) {
                MonoButton(stringResource(R.string.settings_remove), { manager.adBlocker.exceptions.remove(host) })
            }
        }
    }
    if (adding) {
        TextInputDialog(
            stringResource(R.string.settings_exceptions_add), "", stringResource(R.string.settings_exceptions_placeholder), stringResource(R.string.dialog_ok),
            { manager.adBlocker.exceptions.add(it) }, { adding = false },
            validate = { com.voluene.monobrowser.adblock.HostUtils.normalizeHost(it) != null }, keyboardType = KeyboardType.Uri,
        )
    }
}

// ---- site permissions ----

@Composable
private fun PermissionsPage(manager: TabManager, onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var version by remember { mutableIntStateOf(0) }
    var confirmReset by remember { mutableStateOf(false) }
    val decisions = remember(version) { manager.sitePermissionList }
    SubPage(stringResource(R.string.settings_permissions), onBack) {
        Text(stringResource(R.string.settings_permissions_page_hint), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.padding(16.dp))
        MonoButton(stringResource(R.string.settings_permissions_reset_all), { confirmReset = true }, Modifier.padding(horizontal = 16.dp).fillMaxWidth(), enabled = decisions.isNotEmpty())
        Box(Modifier.height(12.dp))
        if (decisions.isEmpty()) {
            Text(stringResource(R.string.settings_permissions_empty), color = scheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.padding(16.dp))
        }
        decisions.forEach { d: SitePermissionStore.Decision ->
            val permission = stringResource(
                when (d.permission) {
                    SitePermission.CAMERA -> R.string.permission_camera
                    SitePermission.MICROPHONE -> R.string.permission_microphone
                    SitePermission.LOCATION -> R.string.permission_location
                },
            )
            val verdict = stringResource(if (d.allowed) R.string.perm_allow else R.string.perm_deny)
            SettingRow(SitePermissionStore.hostOf(d.origin), "$permission  ·  $verdict", onClick = null) {
                MonoButton(stringResource(R.string.settings_permissions_reset), { manager.forgetSitePermission(d.origin, d.permission); version++ })
            }
        }
    }
    if (confirmReset) {
        ConfirmDialog(
            stringResource(R.string.settings_permissions_reset_all), stringResource(R.string.settings_permissions_reset_message),
            stringResource(R.string.settings_permissions_reset), { manager.resetSitePermissions(); version++ }, { confirmReset = false },
        )
    }
}

// ---- licences ----

@Composable
private fun LicensesPage(onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val text = remember { runCatching { context.resources.openRawResource(R.raw.third_party_notices).bufferedReader().use { it.readText() } }.getOrDefault("") }
    SubPage(stringResource(R.string.about_licenses), onBack) {
        Text(text, color = scheme.onBackground, fontSize = 13.sp, modifier = Modifier.padding(16.dp), overflow = TextOverflow.Clip)
    }
}

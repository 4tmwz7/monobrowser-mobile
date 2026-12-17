package com.voluene.monobrowser.ui.start

import android.text.format.Formatter
import androidx.compose.ui.draw.clip
import com.voluene.monobrowser.ui.common.handCursor
import com.voluene.monobrowser.ui.common.mouseButtons
import com.voluene.monobrowser.ui.common.cutoutPadding
import androidx.compose.foundation.layout.heightIn

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.filled.MoreVert
import com.voluene.monobrowser.ui.common.IconButton
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.voluene.monobrowser.settings.ThemeMode
import com.voluene.monobrowser.ui.common.MonoSwitch
import com.voluene.monobrowser.ui.common.cappedLineHeight
import com.voluene.monobrowser.ui.common.cappedSp
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.voluene.monobrowser.browser.FaviconStore
import com.voluene.monobrowser.data.Bookmark
import com.voluene.monobrowser.data.BookmarkFolder
import com.voluene.monobrowser.data.StartContent
import com.voluene.monobrowser.ui.browser.MenuIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.data.ClosedTab
import com.voluene.monobrowser.data.TopSite
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.util.UrlUtils
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * What a blank tab shows instead of an empty page: a clock, a search field (opens the command palette), the most
 * visited sites as monogram tiles (long-press for options) and recently closed tabs. Private tabs get an inverted
 * page that explains what is (not) kept.
 *
 * On wide landscape windows ([twoPane], see `WindowClass.startTwoPane`) it is laid out in two panes and replaces the
 * address bar: the clock with quick settings and statistics on the left, the search field with the tabs and menu
 * buttons ([header]) above the sites, bookmarks and lists on the right.
 */
@Composable
fun StartPage(
    isPrivate: Boolean,
    topSites: List<TopSite>?,
    showTopSites: Boolean,
    recentlyClosed: List<ClosedTab>,
    readingList: List<com.voluene.monobrowser.reader.SavedArticleInfo> = emptyList(),
    onOpenSaved: (com.voluene.monobrowser.reader.SavedArticleInfo) -> Unit = {},
    onShowReadingList: () -> Unit = {},
    onSearch: () -> Unit,
    onOpen: (String) -> Unit,
    onSiteOptions: (TopSite) -> Unit,
    onReopen: (ClosedTab) -> Unit,
    /** Bookmarks the user put on the start page; null = not shown (setting off). */
    bookmarks: StartBookmarks? = null,
    onBookmarkOptions: (Bookmark) -> Unit = {},
    onFolderOptions: (BookmarkFolder) -> Unit = {},
    onOpenFolder: (BookmarkFolder) -> Unit = {},
    onPickBookmarks: () -> Unit = {},
    icons: StartIcons = StartIcons(),
    background: StartBackgroundImage? = null,
    /** The page reaches under the status bar (a picture is drawn there): the content keeps clear of it itself. */
    underStatusBar: Boolean = false,
    /** Two panes with a header row instead of the address bar (needs [header]). */
    twoPane: Boolean = false,
    header: StartHeader? = null,
    /** Left pane of normal tabs: switches and shortcuts / numbers. Null = not shown. */
    quick: StartQuick? = null,
    stats: StartStats? = null,
    /** One pane of a split view: the window is wide but this page is only about half of it (4 tiles per row). */
    pane: Boolean = false,
    modifier: Modifier = Modifier,
    /** Room the content leaves at its ends for something lying over the page (the floating address bar). */
    barPadding: PaddingValues = PaddingValues(),
) {
    val scheme = MaterialTheme.colorScheme
    val bg = if (isPrivate) scheme.onBackground else scheme.background
    val fg = if (isPrivate) scheme.background else scheme.onBackground
    // 4 tiles on phones (3 on a 320 dp phone with a large font), 6 where the 640 dp column has room.
    val columns = if (pane) 4 else com.voluene.monobrowser.ui.common.rememberWindowClass().startTileColumns
    val statusBar = if (underStatusBar) Modifier.statusBarsPadding() else Modifier
    // Bookmarks, top sites, reading list and recently closed: the same sections in both layouts, [cols] tiles per row.
    val sections: @Composable ColumnScope.(Int) -> Unit = { cols ->
        StartSections(
            cols, fg, bg, icons, bookmarks, onOpen, onBookmarkOptions, onFolderOptions, onOpenFolder, onPickBookmarks,
            showTopSites, topSites, onSiteOptions, readingList, onOpenSaved, onShowReadingList, recentlyClosed, onReopen,
        )
    }

    Box(modifier.fillMaxSize().background(bg), contentAlignment = Alignment.TopCenter) {
        // The user's own picture (never on private tabs): in the theme's colours when greyscale, dimmed by a bg-coloured veil.
        if (background != null && !isPrivate) {
            Image(
                background.image, contentDescription = null, contentScale = ContentScale.Crop,
                colorFilter = if (background.grayscale) GreyScale else null, modifier = Modifier.fillMaxSize(),
            )
            Box(Modifier.fillMaxSize().background(bg.copy(alpha = background.dim)))
        }
        if (twoPane && header != null) {
            Row(
                Modifier.then(statusBar).cutoutPadding().widthIn(max = TWO_PANE_MAX_WIDTH).fillMaxSize().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(48.dp),
            ) {
                Column(Modifier.weight(0.4f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 32.dp)) {
                    Clock(fg, big = true)
                    if (isPrivate) {
                        PrivateNote(fg)
                    } else {
                        if (quick != null) QuickSettings(quick, fg, bg)
                        if (stats != null) Stats(stats, fg, bg)
                    }
                }
                Column(Modifier.weight(0.6f).fillMaxHeight()) {
                    StartHeaderRow(header, fg, onSearch, Modifier.padding(top = 32.dp))
                    if (!isPrivate) {
                        // Tiles at most ~110 dp wide: as many columns as the pane's width needs.
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                            val cols = kotlin.math.ceil((maxWidth.value + TILE_GAP) / (MAX_TILE_DP + TILE_GAP)).toInt().coerceIn(4, 8)
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) { sections(cols) }
                        }
                    }
                }
            }
        } else {
            Column(
                Modifier.then(statusBar).cutoutPadding().widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(barPadding).padding(horizontal = 20.dp, vertical = 32.dp),
            ) {
                Clock(fg)
                Spacer(Modifier.height(24.dp))
                SearchField(fg, onSearch)
                if (isPrivate) PrivateNote(fg) else sections(columns)
            }
        }
    }
}

private val TWO_PANE_MAX_WIDTH = 1200.dp
private const val MAX_TILE_DP = 110f
private const val TILE_GAP = 12f

/** What a private tab's start page explains. */
@Composable
private fun PrivateNote(fg: Color) {
    Column(Modifier.padding(top = 32.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Lock, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
            Text(
                stringResource(R.string.start_private_title).uppercase(), color = fg, fontSize = 13.sp,
                fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, modifier = Modifier.padding(start = 8.dp),
            )
        }
        Text(
            stringResource(R.string.start_private_text), color = fg.copy(alpha = 0.8f), fontSize = 15.sp,
            lineHeight = 22.sp, modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun ColumnScope.StartSections(
    columns: Int,
    fg: Color,
    bg: Color,
    icons: StartIcons,
    bookmarks: StartBookmarks?,
    onOpen: (String) -> Unit,
    onBookmarkOptions: (Bookmark) -> Unit,
    onFolderOptions: (BookmarkFolder) -> Unit,
    onOpenFolder: (BookmarkFolder) -> Unit,
    onPickBookmarks: () -> Unit,
    showTopSites: Boolean,
    topSites: List<TopSite>?,
    onSiteOptions: (TopSite) -> Unit,
    readingList: List<com.voluene.monobrowser.reader.SavedArticleInfo>,
    onOpenSaved: (com.voluene.monobrowser.reader.SavedArticleInfo) -> Unit,
    onShowReadingList: () -> Unit,
    recentlyClosed: List<ClosedTab>,
    onReopen: (ClosedTab) -> Unit,
) {
    if (bookmarks != null) {
        val content = bookmarks.content
        if (content.isEmpty) {
            if (bookmarks.anyBookmarks) {
                Text(
                    stringResource(R.string.start_pick_bookmarks), color = fg.copy(alpha = 0.7f), fontSize = 13.sp,
                    modifier = Modifier.padding(top = 24.dp).fillMaxWidth().clip(com.voluene.monobrowser.ui.theme.MonoShape.medium).border(1.dp, fg.copy(alpha = 0.25f), com.voluene.monobrowser.ui.theme.MonoShape.medium)
                        .background(bg.copy(alpha = 0.6f)).clickable(role = Role.Button, onClick = onPickBookmarks).padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }
        } else {
            val editLabel = stringResource(R.string.start_bookmarks_edit)
            if (content.bookmarks.isNotEmpty()) {
                SectionTitle(stringResource(R.string.start_bookmarks), fg, action = editLabel, onAction = onPickBookmarks)
                val bookmarkTiles = remember(content.bookmarks, onOpen, onBookmarkOptions) {
                    content.bookmarks.map { b -> bookmarkTile(b, onOpen) { onBookmarkOptions(b) } }
                }
                TileGrid(bookmarkTiles, columns, fg, bg, icons)
            }
            content.folders.forEachIndexed { index, section ->
                // Only folders chosen: no empty "Bookmarks" header, "Edit" sits with the first folder.
                val first = content.bookmarks.isEmpty() && index == 0
                SectionTitle(
                    section.folder.name, fg, action = if (first) editLabel else null, onAction = onPickBookmarks,
                    onLongClick = { onFolderOptions(section.folder) }, topPadding = if (first) 32.dp else 24.dp,
                )
                if (section.bookmarks.isEmpty() && section.subfolders.isEmpty()) {
                    Text(stringResource(R.string.start_folder_empty), color = fg.copy(alpha = 0.6f), fontSize = 14.sp)
                } else {
                    val folderTiles = remember(section, onOpen, onOpenFolder, onFolderOptions, onBookmarkOptions) {
                        section.subfolders.map { f -> StartTile("f${f.id}", f.name, null, TileKind.FOLDER, { onOpenFolder(f) }, { onFolderOptions(f) }) } +
                            section.bookmarks.map { b -> bookmarkTile(b, onOpen) { onBookmarkOptions(b) } }
                    }
                    TileGrid(folderTiles, columns, fg, bg, icons)
                }
            }
        }
    }

    if (showTopSites && topSites != null) {
        SectionTitle(stringResource(R.string.start_top_sites), fg)
        if (topSites.isEmpty()) {
            Text(stringResource(R.string.start_empty), color = fg.copy(alpha = 0.6f), fontSize = 14.sp)
        } else {
            val siteTiles = remember(topSites, onOpen, onSiteOptions) {
                topSites.map { site ->
                    StartTile(
                        "s${site.host}", TopSites.label(site.host), site.host, if (site.pinned) TileKind.PINNED else TileKind.SITE,
                        { onOpen(site.url) }, { onSiteOptions(site) }, description = site.title.ifBlank { site.host },
                    )
                }
            }
            TileGrid(siteTiles, columns, fg, bg, icons)
        }
    }

    if (readingList.isNotEmpty()) {
        SectionTitle(stringResource(R.string.reading_list), fg)
        Column(Modifier.fillMaxWidth().clip(com.voluene.monobrowser.ui.theme.MonoShape.medium).border(1.dp, fg.copy(alpha = 0.25f), com.voluene.monobrowser.ui.theme.MonoShape.medium).background(bg.copy(alpha = 0.7f))) {
            readingList.take(MAX_RECENT).forEachIndexed { index, item ->
                if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(fg.copy(alpha = 0.12f)))
                Column(Modifier.fillMaxWidth().clickable { onOpenSaved(item) }.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(item.title.ifBlank { item.url }, color = fg, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val minutes = if (item.hasText) stringResource(R.string.reader_minutes, item.minutes) else ""
                    val size = if (item.hasCopy) stringResource(R.string.offline_copy_size, Formatter.formatShortFileSize(LocalContext.current, item.offlineBytes)) else ""
                    Text(
                        listOf(item.site, minutes, size).filter { it.isNotBlank() }.joinToString("  \u00b7  "),
                        color = fg.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (readingList.size > MAX_RECENT) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(fg.copy(alpha = 0.12f)))
                Text(
                    stringResource(R.string.reading_show_all, readingList.size), color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onShowReadingList).padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }
        }
    }

    if (recentlyClosed.isNotEmpty()) {
        SectionTitle(stringResource(R.string.start_recently_closed), fg)
        Column(Modifier.fillMaxWidth().clip(com.voluene.monobrowser.ui.theme.MonoShape.medium).border(1.dp, fg.copy(alpha = 0.25f), com.voluene.monobrowser.ui.theme.MonoShape.medium).background(bg.copy(alpha = 0.7f))) {
            recentlyClosed.take(MAX_RECENT).forEachIndexed { index, closed ->
                if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(fg.copy(alpha = 0.12f)))
                Column(
                    Modifier.fillMaxWidth().clickable { onReopen(closed) }.padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    val label = UrlUtils.shortUrlLabel(closed.url)
                    Text(
                        closed.title.ifBlank { label }, color = fg, fontSize = 15.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(label, color = fg.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private const val MAX_RECENT = 3

@Composable
private fun Clock(fg: Color, big: Boolean = false) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            // Wake up right after the next minute boundary.
            delay(60_000L - now % 60_000L + 50L)
            now = System.currentTimeMillis()
        }
    }
    val locale = Locale.getDefault()
    val zoned = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
    val time = remember(now, locale) { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(zoned) }
    val date = remember(now, locale) { DateTimeFormatter.ofPattern("EEEE, d MMMM", locale).format(zoned) }
    // One line whatever the system font size / window width: shrinks (down to 32 sp) instead of being cut off.
    // The big clock of the two-pane page may grow to 88 sp.
    val max = if (big) 88 else 64
    androidx.compose.foundation.text.BasicText(
        time,
        style = androidx.compose.ui.text.TextStyle(color = fg, fontSize = max.sp, fontWeight = FontWeight.Light, lineHeight = (max + 4).sp, letterSpacing = (-1).sp),
        maxLines = 1, softWrap = false,
        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 32.sp, maxFontSize = max.sp, stepSize = 4.sp),
    )
    Text(date.replaceFirstChar { it.titlecase(locale) }, color = fg.copy(alpha = 0.65f), fontSize = if (big) 20.sp else 16.sp)
}

@Composable
private fun SearchField(fg: Color, onSearch: () -> Unit, modifier: Modifier = Modifier) {
    val hint = stringResource(R.string.address_hint)
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).border(2.dp, fg, com.voluene.monobrowser.ui.theme.MonoShape.medium)
            .clickable(onClickLabel = hint, role = Role.Button, onClick = onSearch).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = fg, modifier = Modifier.size(22.dp))
        Text(hint, color = fg.copy(alpha = 0.55f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 10.dp))
    }
}

/** Buttons of the two-pane page's header row, the ones the address bar has beside its field. */
@androidx.compose.runtime.Immutable
data class StartHeader(val tabCount: Int, val onTabs: () -> Unit, val onNewTab: () -> Unit, val onMenu: () -> Unit)

/** Quick settings of the left pane: the current values and what flipping them does (the same code paths as Settings). */
@androidx.compose.runtime.Immutable
data class StartQuick(
    val adblock: Boolean,
    val onAdblock: (Boolean) -> Unit,
    val httpsOnly: Boolean,
    val onHttpsOnly: (Boolean) -> Unit,
    val themeMode: ThemeMode,
    /**
     * False when the chosen colour theme is fixed (a preset or the custom theme: it has one look, whatever the mode is):
     * the light / dark button would do nothing, so it is left out.
     */
    val themeModeApplies: Boolean = true,
    /** Next light/dark choice (system -> light -> dark). */
    val onTheme: () -> Unit,
    val onPrivateTab: () -> Unit,
    val onSettings: () -> Unit,
)

/**
 * Numbers of the left pane. [pagesToday] and [memoryKb] null = not measured yet (shown as a dash); [blocks] holds the
 * blocked-request counters of normal tabs (today and total, with the bytes they would have cost).
 */
@androidx.compose.runtime.Immutable
data class StartStats(val pagesToday: Int?, val blocks: com.voluene.monobrowser.adblock.BlockSnapshot, val memoryKb: Long?)

/** Search field plus the tabs counter and the menu button: what the address bar offers, for the page without a bar. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StartHeaderRow(header: StartHeader, fg: Color, onSearch: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SearchField(fg, onSearch, Modifier.weight(1f))
        val tabsLabel = stringResource(R.string.action_tabs, header.tabCount)
        Box(
            // Like the bar's counter: 32 dp square that widens with a large font.
            Modifier.padding(start = 12.dp, end = 6.dp).defaultMinSize(32.dp, 32.dp).border(1.dp, fg, com.voluene.monobrowser.ui.theme.MonoShape.medium)
                .mouseButtons(onSecondary = header.onNewTab)
                .combinedClickable(
                    onClickLabel = tabsLabel, onLongClickLabel = stringResource(R.string.tab_new),
                    role = Role.Button, onLongClick = header.onNewTab, onClick = header.onTabs,
                ).handCursor(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                header.tabCount.toString(), color = fg, fontSize = cappedSp(14f), lineHeight = cappedLineHeight(14f), maxLines = 1,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        IconButton(onClick = header.onMenu, modifier = Modifier.size(44.dp)) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_menu), tint = fg)
        }
    }
}

@Composable
private fun Divider(fg: Color) = Box(Modifier.fillMaxWidth().height(1.dp).background(fg.copy(alpha = 0.12f)))

/** Switches for the settings people flip most (one tap here, the same stored setting as in Settings) and two shortcuts. */
@Composable
private fun QuickSettings(q: StartQuick, fg: Color, bg: Color) {
    SectionTitle(stringResource(R.string.start_quick_settings), fg, topPadding = 40.dp)
    Column(Modifier.fillMaxWidth().clip(com.voluene.monobrowser.ui.theme.MonoShape.medium).border(1.dp, fg.copy(alpha = 0.25f), com.voluene.monobrowser.ui.theme.MonoShape.medium).background(bg.copy(alpha = 0.7f))) {
        QuickSwitch(stringResource(R.string.settings_adblock), q.adblock, q.onAdblock, fg)
        Divider(fg)
        QuickSwitch(stringResource(R.string.settings_https_only), q.httpsOnly, q.onHttpsOnly, fg)
        if (q.themeModeApplies) {
            Divider(fg)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = q.onTheme).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.settings_mode), color = fg, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(end = 12.dp))
                Text(
                    stringResource(
                        when (q.themeMode) {
                            ThemeMode.SYSTEM -> R.string.settings_mode_system
                            ThemeMode.LIGHT -> R.string.settings_mode_light
                            ThemeMode.DARK -> R.string.settings_mode_dark
                        },
                    ).uppercase(),
                    color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, textAlign = TextAlign.End,
                )
            }
        }
        Divider(fg)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            QuickButton(stringResource(R.string.tab_new_private), fg, q.onPrivateTab, Modifier.weight(1f))
            Box(Modifier.width(1.dp).fillMaxHeight().background(fg.copy(alpha = 0.12f)))
            QuickButton(stringResource(R.string.menu_settings), fg, q.onSettings, Modifier.weight(1f))
        }
    }
}

/** One switch row: the whole row is the (keyboard focusable) switch; the label reads as part of it. */
@Composable
private fun QuickSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit, fg: Color) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = fg, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(end = 12.dp))
        // A tap on the switch itself toggles through MonoSwitch; for the keyboard and screen readers the row above is
        // the one control (the switch is neither a second focus stop nor a second node).
        MonoSwitch(checked, onChange, Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false })
    }
}

@Composable
private fun QuickButton(label: String, fg: Color, onClick: () -> Unit, modifier: Modifier) {
    Text(
        label.uppercase(), color = fg,
        fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, textAlign = TextAlign.Center, maxLines = 2,
        modifier = modifier.clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp, vertical = 14.dp),
    )
}

@Composable
private fun Stats(stats: StartStats, fg: Color, bg: Color) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val b = stats.blocks
    SectionTitle(stringResource(R.string.start_stats), fg, topPadding = 32.dp)
    Column(Modifier.fillMaxWidth().clip(com.voluene.monobrowser.ui.theme.MonoShape.medium).border(1.dp, fg.copy(alpha = 0.25f), com.voluene.monobrowser.ui.theme.MonoShape.medium).background(bg.copy(alpha = 0.7f))) {
        StatRow(stringResource(R.string.start_stat_pages_today), stats.pagesToday?.let { StatsFormat.count(it.toLong(), locale) } ?: DASH, fg)
        Divider(fg)
        StatRow(
            stringResource(R.string.start_stat_blocked),
            stringResource(R.string.start_stat_blocked_value, StatsFormat.count(b.today, locale), StatsFormat.count(b.total, locale)), fg,
        )
        Divider(fg)
        StatRow(
            stringResource(R.string.start_stat_saved),
            stringResource(R.string.start_stat_saved_value, sizeText(context, b.bytesTotal), durationText(b.timeTotalMs, locale)), fg,
            secondary = stringResource(R.string.start_stat_saved_today, sizeText(context, b.bytesToday), durationText(b.timeTodayMs, locale)),
        )
        Divider(fg)
        StatRow(stringResource(R.string.start_stat_memory), stats.memoryKb?.let { sizeText(context, it * 1024) } ?: DASH, fg)
    }
}

/**
 * This process's total proportional set size in KB, measured now (blocking: call off the main thread; `Debug.getMemoryInfo`
 * is not cached, unlike ActivityManager's rate-limited answer). The WebView's renderer processes run under another
 * uid and are not part of it.
 */
fun ownMemoryKb(): Long = android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }.totalPss.toLong()

private const val DASH = "\u2013"

private fun sizeText(context: android.content.Context, bytes: Long): String =
    android.text.format.Formatter.formatShortFileSize(context, bytes.coerceAtLeast(0))

@Composable
/** "≈ 12 min" / "≈ 1.5 h", but "< 1 min" (already a bound, no "≈"). */
private fun durationText(ms: Long, locale: Locale): String {
    val d = StatsFormat.roughDuration(ms)
    return when (d.unit) {
        RoughDuration.Unit.UNDER_MINUTE -> stringResource(R.string.start_unit_under_minute)
        RoughDuration.Unit.MINUTES -> "\u2248 " + stringResource(R.string.start_unit_min, StatsFormat.durationNumber(d, locale))
        RoughDuration.Unit.HOURS -> "\u2248 " + stringResource(R.string.start_unit_h, StatsFormat.durationNumber(d, locale))
    }
}

/** A label with its value under it (values like "128 today · 15 402 total" are long), an optional smaller line below. */
@Composable
private fun StatRow(label: String, value: String, fg: Color, secondary: String? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(label, color = fg.copy(alpha = 0.7f), fontSize = 12.sp)
        Text(value, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
        if (secondary != null) Text(secondary, color = fg.copy(alpha = 0.6f), fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SectionTitle(
    text: String, fg: Color, action: String? = null, onAction: () -> Unit = {}, onLongClick: (() -> Unit)? = null, topPadding: androidx.compose.ui.unit.Dp = 32.dp,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = topPadding, bottom = 12.dp)
            .then(if (onLongClick != null) Modifier.mouseButtons(onSecondary = onLongClick).combinedClickable(onLongClick = onLongClick, onClick = {}) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text.uppercase(), color = fg.copy(alpha = 0.6f), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (action != null) {
            Text(
                action.uppercase(), color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, maxLines = 1,
                modifier = Modifier.padding(start = 12.dp).clickable(role = Role.Button, onClick = onAction).padding(vertical = 4.dp),
            )
        }
    }
}

/** What a tile stands for: a site (top sites), a pinned site, a bookmark or a folder. */
internal enum class TileKind { SITE, PINNED, BOOKMARK, FOLDER }

/** One tile of the start page: the same look for top sites, pinned sites, bookmarks and folders. */
internal data class StartTile(
    val key: String,
    val label: String,
    /** Host key of the favicon (null = none, e.g. folders). */
    val host: String?,
    val kind: TileKind,
    val onClick: () -> Unit,
    val onLongClick: () -> Unit,
    val description: String = label,
)

private fun bookmarkTile(b: Bookmark, onOpen: (String) -> Unit, onOptions: () -> Unit): StartTile {
    val host = TopSites.hostKey(b.url)
    val label = b.title.ifBlank { host?.let(TopSites::label) ?: UrlUtils.shortUrlLabel(b.url) }
    return StartTile("b${b.id}", label, host, TileKind.BOOKMARK, { onOpen(b.url) }, onOptions)
}

/** Bookmarks for the start page: the chosen content, and whether any bookmark exists (for the "choose" hint). */
@androidx.compose.runtime.Immutable
data class StartBookmarks(val content: StartContent, val anyBookmarks: Boolean)

/** How tiles draw site icons: [store] null or [show] false = letters only. */
@androidx.compose.runtime.Immutable
data class StartIcons(val store: FaviconStore? = null, val show: Boolean = false, val grayscale: Boolean = true)

/** The user's start page picture, decoded once; [dim] is the opacity of the veil in the theme's background colour. */
@androidx.compose.runtime.Immutable
data class StartBackgroundImage(val image: ImageBitmap, val dim: Float, val grayscale: Boolean)

private val GreyScale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TileGrid(tiles: List<StartTile>, columns: Int, fg: Color, bg: Color, icons: StartIcons) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        tiles.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (i in 0 until columns) {
                    val tile = row.getOrNull(i)
                    if (tile == null) {
                        Box(Modifier.weight(1f))
                        continue
                    }
                    Column(
                        Modifier.weight(1f).mouseButtons(onSecondary = tile.onLongClick)
                            .combinedClickable(onClickLabel = tile.description, onLongClick = tile.onLongClick, onClick = tile.onClick).handCursor(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val filled = tile.kind == TileKind.PINNED
                        // A constant square: the icon appears in it without moving anything (letters meanwhile).
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(1f).clip(com.voluene.monobrowser.ui.theme.MonoShape.medium).background(if (filled) fg else bg).border(1.dp, fg, com.voluene.monobrowser.ui.theme.MonoShape.medium),
                            contentAlignment = Alignment.Center,
                        ) {
                            // A tiny icon blown up to this size is mush: the letter tile then.
                            val icon = (if (tile.host != null && icons.show) rememberFavicon(icons.store, tile.host) else null)
                                ?.takeIf { com.voluene.monobrowser.browser.FaviconPolicy.isSharpEnough(it.width, it.height) }
                            when {
                                tile.kind == TileKind.FOLDER -> Icon(MenuIcons.Folder, contentDescription = null, tint = fg, modifier = Modifier.fillMaxWidth(0.5f).aspectRatio(1f))
                                icon != null -> Box(
                                    Modifier.fillMaxWidth(0.62f).aspectRatio(1f).background(bg), contentAlignment = Alignment.Center,
                                ) {
                                    Image(
                                        icon, contentDescription = null, contentScale = ContentScale.Fit,
                                        colorFilter = if (icons.grayscale) GreyScale else null,
                                        modifier = Modifier.fillMaxWidth(0.8f).aspectRatio(1f),
                                    )
                                }
                                else -> Text(
                                    monogram(tile.label), color = if (filled) bg else fg, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                        Text(
                            tile.label, color = fg, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

/** The stored icon of [host], read off the main thread and reloaded when the cache changes. */
@Composable
internal fun rememberFavicon(store: FaviconStore?, host: String): ImageBitmap? {
    if (store == null) return null
    val cleared by store.version.collectAsState()
    // Only this host's saves reload the tile (a global counter restarted every tile's disk read on each new icon).
    val saved by remember(store, host) { store.savedVersion(host) }.collectAsState(0)
    val cached = store.peek(host)
    val icon by produceState(cached, store, host, cleared, saved) {
        val hit = store.peek(host)
        if (hit != null) {
            value = hit
            return@produceState
        }
        if (store.isKnownMissing(host)) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) { store.load(host) }
    }
    return icon
}

/** One or two letters for a tile: `github` -> `G`, `my-site` -> `MS`. */
internal fun monogram(label: String): String {
    val parts = label.split('-', '_', ' ').filter { it.isNotEmpty() }
    val letters = if (parts.size >= 2) "${parts[0].first()}${parts[1].first()}" else label.take(1)
    return letters.uppercase().ifEmpty { "?" }
}

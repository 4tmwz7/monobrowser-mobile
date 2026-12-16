package com.voluene.monobrowser.ui.cost

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.cost.AppTotals
import com.voluene.monobrowser.cost.CostCounters
import com.voluene.monobrowser.cost.CostFormat
import com.voluene.monobrowser.cost.CostModel
import com.voluene.monobrowser.cost.CostSnapshot
import com.voluene.monobrowser.cost.SiteCostPanel
import com.voluene.monobrowser.cost.SiteTotal
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.ScreenScaffold
import com.voluene.monobrowser.util.UrlUtils
import com.voluene.monobrowser.ui.theme.accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

/** How often the open screens refresh the numbers (they are cheap, computed on request). */
private const val REFRESH_MS = 2_000L

/** The costs of the tabs, refreshed while the caller is composed (a tab switcher or the cost screen is open). */
@Composable
fun rememberCostSnapshot(manager: TabManager, enabled: Boolean = true): CostSnapshot =
    rememberCostSnapshotState(manager, enabled).value

/**
 * State holder for the tabs' costs: callers that pass the [State] down to leaf composables (badge / cost line)
 * avoid recomposing the whole switcher or sidebar every [REFRESH_MS].
 */
@Composable
fun rememberCostSnapshotState(manager: TabManager, enabled: Boolean = true): State<CostSnapshot> =
    produceState(CostSnapshot(), manager, enabled) {
        if (!enabled) { value = CostSnapshot(); return@produceState }
        while (true) {
            value = withContext(Dispatchers.Default) { manager.costSnapshot() }
            delay(REFRESH_MS)
        }
    }

@Composable
private fun currentLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

/** The "Page cost" screen: tabs by cost, top sites (today / 7 days), what Android itself counts, how it is estimated. */
@Composable
fun PageCostScreen(manager: TabManager, onClose: () -> Unit) {
    ScreenScaffold(stringResource(R.string.cost_title), onClose) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()) { PageCostBody(manager) }
    }
}

/** The content of the cost screen (also a page of Settings); not scrollable on its own. */
@Composable
fun PageCostBody(manager: TabManager) {
    val scheme = MaterialTheme.colorScheme
    val locale = currentLocale()
    val tabs by manager.tabs.collectAsState()
    val settings by manager.settings.collectAsState()
    val snapshot = rememberCostSnapshot(manager, settings.pageCostEnabled)
    var days by remember { mutableIntStateOf(1) }
    val sites by produceState(emptyList<SiteTotal>(), manager, days) {
        while (true) {
            value = withContext(Dispatchers.IO) { manager.costSites(days, SITES_SHOWN) }
            delay(REFRESH_MS * 2)
        }
    }
    val app by produceState(AppTotals(null, 0), manager) {
        while (true) {
            value = withContext(Dispatchers.IO) { manager.costAppTotals() }
            delay(REFRESH_MS * 2)
        }
    }

    Text(stringResource(R.string.cost_estimates_note), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(16.dp))
    if (!settings.pageCostEnabled) {
        Text(stringResource(R.string.cost_off), color = scheme.onBackground, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }

    // ---- Open tabs (private ones only as one line: nothing of them is named or saved) ----
    CostSection(stringResource(R.string.cost_section_tabs))
    val normal = tabs.filter { !it.isPrivate }.mapNotNull { tab -> snapshot.tabs[tab.id]?.let { tab to it } }.sortedByDescending { it.second.totalMah }
    val maxMah = normal.firstOrNull()?.second?.totalMah ?: 0.0
    if (normal.isEmpty()) {
        Text(stringResource(R.string.cost_none), color = scheme.onBackground.copy(alpha = 0.6f), fontSize = 14.sp, modifier = Modifier.padding(16.dp))
    }
    normal.forEach { (tab, view) ->
        val capacity = snapshot.capacityMah
        CostRow(
            title = tab.title.ifBlank { UrlUtils.shortUrlLabel(tab.url).ifBlank { stringResource(R.string.tab_untitled) } },
            line = stringResource(
                R.string.cost_row_stats,
                CostFormat.battery(CostModel.batteryPercent(view.totalMah, capacity), locale),
                CostFormat.data(view.totals.bytes, view.totals.estBytes, locale),
                CostFormat.share(view.busyFraction, locale),
            ),
            detail = stringResource(R.string.cost_row_rate, CostFormat.battery(CostModel.percentOver(RATE_MINUTES, view.mahPerHour, capacity), locale)),
            fraction = CostFormat.barFraction(view.totalMah, maxMah),
            badge = if (view.slowed) stringResource(R.string.tab_slowed_badge) else null,
        )
    }
    val privateViews = tabs.filter { it.isPrivate }.mapNotNull { snapshot.tabs[it.id] }
    if (privateViews.isNotEmpty()) {
        val battery = CostModel.batteryPercent(privateViews.sumOf { it.totalMah }, snapshot.capacityMah)
        CostRow(
            title = stringResource(R.string.cost_private_tabs, privateViews.size),
            line = stringResource(
                R.string.cost_private_stats, CostFormat.battery(battery, locale),
                CostFormat.data(privateViews.sumOf { it.totals.bytes }, privateViews.sumOf { it.totals.estBytes }, locale),
            ),
            detail = null, fraction = 0f, badge = null,
        )
    }

    // ---- Sites ----
    CostSection(stringResource(R.string.cost_section_sites))
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MonoButton(stringResource(R.string.cost_period_today), { days = 1 }, Modifier.weight(1f), inverted = days == 1)
        MonoButton(stringResource(R.string.cost_period_week), { days = 7 }, Modifier.weight(1f), inverted = days == 7)
    }
    if (sites.isEmpty()) {
        Text(stringResource(R.string.cost_none_sites), color = scheme.onBackground.copy(alpha = 0.6f), fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
    val maxSite = sites.firstOrNull()?.mah ?: 0.0
    sites.forEach { site ->
        CostRow(
            title = site.host,
            line = stringResource(
                R.string.cost_row_site,
                CostFormat.battery(CostModel.batteryPercent(site.mah, snapshot.capacityMah), locale),
                CostFormat.data(site.counters.bytes, site.counters.estBytes, locale),
                CostFormat.cpuTime(CostModel.cpuBusyMs(site.counters), locale),
            ),
            detail = null, fraction = CostFormat.barFraction(site.mah, maxSite), badge = null,
        )
    }

    // ---- What Android counts ----
    CostSection(stringResource(R.string.cost_section_app))
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            app.networkBytes?.let { stringResource(R.string.cost_app_network, CostFormat.bytes(it, locale)) } ?: stringResource(R.string.cost_app_network_unknown),
            color = scheme.onBackground, fontSize = 14.sp,
        )
        Text(stringResource(R.string.cost_app_cpu, CostFormat.cpuTime(app.cpuMs.toDouble(), locale)), color = scheme.onBackground, fontSize = 14.sp)
        Text(stringResource(R.string.cost_app_hint), color = scheme.onBackground.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 16.sp)
    }

    // ---- Method ----
    CostSection(stringResource(R.string.cost_section_method))
    Text(stringResource(R.string.cost_method), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(16.dp))
    MonoButton(stringResource(R.string.settings_cost_reset), { manager.resetPageCost() }, Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).fillMaxWidth())
}

private const val SITES_SHOWN = 15
private const val RATE_MINUTES = 20.0

@Composable
private fun CostSection(title: String) {
    val scheme = MaterialTheme.colorScheme
    Text(
        title.uppercase(), color = scheme.onBackground, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
        modifier = Modifier.fillMaxWidth().background(scheme.surfaceVariant).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** A name, its numbers and a bar showing its share of the most expensive row (a rectangle; no colour). */
@Composable
private fun CostRow(title: String, line: String, detail: String?, fraction: Float, badge: String?) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(title, color = scheme.onBackground, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (badge != null) {
                Text(
                    badge.uppercase(), color = scheme.background, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp,
                    modifier = Modifier.padding(start = 8.dp).background(scheme.onBackground).padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
        if (fraction > 0f) CostBar(fraction, Modifier.padding(vertical = 5.dp))
        Text(line, color = scheme.onBackground.copy(alpha = 0.75f), fontSize = 13.sp)
        if (detail != null) Text(detail, color = scheme.onBackground.copy(alpha = 0.55f), fontSize = 12.sp)
    }
}

@Composable
internal fun CostBar(fraction: Float, modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 3.dp) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().height(height).background(scheme.outlineVariant)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(height).background(accent.fill))
    }
}

/** The cost of the open page for the Site information sheet; [panelOf] is asked again while it is shown. */
@Composable
fun PageCostSummary(panelOf: () -> SiteCostPanel) {
    val scheme = MaterialTheme.colorScheme
    val locale = currentLocale()
    val panel by produceState(SiteCostPanel(null, null, CostModel.DEFAULT_CAPACITY_MAH), panelOf) {
        while (true) {
            value = withContext(Dispatchers.IO) { panelOf() }
            delay(REFRESH_MS)
        }
    }
    val view = panel.tab
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (view == null) {
            Text(stringResource(R.string.cost_none_page), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp)
        } else {
            val capacity = panel.capacityMah
            Text(
                stringResource(
                    R.string.cost_site_now,
                    CostFormat.battery(CostModel.percentOver(RATE_MINUTES, view.mahPerHour, capacity), locale),
                    CostFormat.share(view.busyFraction, locale),
                ),
                color = scheme.onBackground, fontSize = 14.sp,
            )
            Text(
                stringResource(
                    R.string.cost_site_tab,
                    CostFormat.battery(CostModel.batteryPercent(view.totalMah, capacity), locale),
                    CostFormat.data(view.totals.bytes, view.totals.estBytes, locale),
                ),
                color = scheme.onBackground.copy(alpha = 0.75f), fontSize = 13.sp,
            )
            if (view.slowed) Text(stringResource(R.string.cost_site_slowed), color = scheme.onBackground, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        panel.site?.takeIf { !it.isEmpty }?.let { site ->
            Text(
                stringResource(
                    R.string.cost_site_today,
                    CostFormat.battery(CostModel.batteryPercent(CostModel.energy(site).total, panel.capacityMah), locale),
                    CostFormat.data(site.bytes, site.estBytes, locale),
                ),
                color = scheme.onBackground.copy(alpha = 0.75f), fontSize = 13.sp,
            )
        }
        Text(stringResource(R.string.cost_estimate_short), color = scheme.onBackground.copy(alpha = 0.5f), fontSize = 11.sp)
    }
}

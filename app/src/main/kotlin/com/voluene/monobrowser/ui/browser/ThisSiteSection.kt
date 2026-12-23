package com.voluene.monobrowser.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.SitePermission
import com.voluene.monobrowser.browser.SitePermissionStore
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.elementpicker.RemovedElement
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.SiteTheme
import com.voluene.monobrowser.settings.SiteZoom
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoSwitch

/** What the "This site" part of the site information changes; every call acts on the site of the tab the sheet is for. */
class SiteActions(
    val onToggleAdblock: () -> Unit = {},
    /** Opens Settings at Ad blocking; null leaves the button out. */
    val onAdblockSettings: (() -> Unit)? = null,
    val onSetDesktop: (Boolean) -> Unit = {},
    val onSetTextZoom: (Int) -> Unit = {},
    val onSetPageZoom: (Int) -> Unit = {},
    /** Forget this site's text size, page zoom and pinch zoom. */
    val onResetZoom: () -> Unit = {},
    val onSetPageTheme: (SiteTheme?) -> Unit = {},
    /** Fingerprint randomization for this site on / off. */
    val onToggleFingerprint: () -> Unit = {},
    /** Cookies of other sites embedded in this site's pages: allow / refuse. */
    val onToggleThirdPartyCookies: () -> Unit = {},
    val onResetPermission: (SitePermission) -> Unit = {},
    val onRestoreElement: (RemovedElement) -> Unit = {},
    /** "Reset all for this site" (the screen asks first). */
    val onResetAll: () -> Unit = {},
)

/**
 * Everything that is remembered or switched per site, in one place: ad blocking, desktop site, text size and page
 * zoom, page theme, fingerprint protection, other sites' cookies, permissions and removed elements, with "Reset all for this site".
 */
@Composable
internal fun ThisSiteSection(
    info: TabManager.SiteInfo,
    blockedCount: Int,
    adblockEnabled: Boolean,
    adblockOnForSite: Boolean,
    desktopMode: Boolean,
    /** Elements the user removed on this site (picker rules in "My rules"). */
    removedElements: List<RemovedElement>,
    actions: SiteActions,
) {
    val scheme = MaterialTheme.colorScheme
    val fg = scheme.onBackground
    SectionTitle(stringResource(R.string.site_this_title))
    ToggleRow(
        title = stringResource(R.string.site_adblock),
        subtitle = if (adblockEnabled) stringResource(R.string.site_adblock_count, blockedCount) else stringResource(R.string.site_adblock_global_off),
        checked = adblockEnabled && adblockOnForSite,
        enabled = adblockEnabled,
        onToggle = actions.onToggleAdblock,
    )
    if (info.isPrivate) PrivateNote()
    actions.onAdblockSettings?.let { MonoButton(stringResource(R.string.settings2_adblock_link), it, Modifier.fillMaxWidth()) }

    // A private tab remembers nothing: its switch is the tab's own mode.
    val desktop = if (info.isPrivate) desktopMode else info.desktopByDefault
    ToggleRow(
        stringResource(R.string.menu_desktop_site),
        stringResource(if (info.isPrivate) R.string.site_desktop_private else R.string.site_desktop_remembered),
        desktop, true, { actions.onSetDesktop(!desktop) },
    )

    StepRow(
        stringResource(R.string.site_text_size), info.textZoom,
        down = { actions.onSetTextZoom(textZoomStep(info.textZoom, up = false)) }.takeIf { info.textZoom > AppSettings.TEXT_ZOOM_STEPS.first() },
        up = { actions.onSetTextZoom(textZoomStep(info.textZoom, up = true)) }.takeIf { info.textZoom < AppSettings.TEXT_ZOOM_STEPS.last() },
    )
    StepRow(
        stringResource(R.string.site_page_zoom), info.pageZoom,
        down = { actions.onSetPageZoom(pageZoomStep(info.pageZoom, up = false)) }.takeIf { info.pageZoom > SiteZoom.PAGE_ZOOM_STEPS.first() },
        up = { actions.onSetPageZoom(pageZoomStep(info.pageZoom, up = true)) }.takeIf { info.pageZoom < SiteZoom.PAGE_ZOOM_STEPS.last() },
    )
    if (info.hasSiteZoom) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val pinch = info.pageScale?.let { stringResource(R.string.site_zoom_pinch, kotlin.math.round(it * 100).toInt()) }.orEmpty()
            Text(pinch, color = fg.copy(alpha = 0.6f), fontSize = 13.sp, modifier = Modifier.weight(1f).padding(end = 12.dp))
            MonoButton(stringResource(R.string.site_zoom_reset), actions.onResetZoom)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.site_page_theme), color = fg, fontSize = 15.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                null to R.string.site_theme_default,
                SiteTheme.LIGHT to R.string.page_theme_light,
                SiteTheme.DARK to R.string.page_theme_dark,
            ).forEach { (theme, label) ->
                MonoButton(stringResource(label), { actions.onSetPageTheme(theme) }, Modifier.weight(1f), inverted = info.pageTheme == theme)
            }
        }
    }

    if (info.fingerprintAvailable) {
        ToggleRow(stringResource(R.string.site_fingerprint), stringResource(R.string.site_fingerprint_hint), info.fingerprintActive, true, actions.onToggleFingerprint)
        if (info.isPrivate) PrivateNote()
    }

    ToggleRow(stringResource(R.string.site_cookies), stringResource(R.string.site_cookies_hint), info.thirdPartyCookies, true, actions.onToggleThirdPartyCookies)
    if (info.isPrivate) PrivateNote()

    Text(stringResource(R.string.site_permissions), color = fg, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    if (info.permissions.isEmpty()) {
        Text(stringResource(R.string.site_permissions_none), color = fg.copy(alpha = 0.7f), fontSize = 13.sp)
    } else {
        info.permissions.forEach { decision -> PermissionRow(decision, actions.onResetPermission) }
    }

    if (removedElements.isNotEmpty()) {
        Text(stringResource(R.string.site_removed_title, removedElements.size), color = fg, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        removedElements.forEach { element ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    element.selector, color = fg, fontSize = 13.sp, fontFamily = FontFamily.Monospace,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                MonoButton(stringResource(R.string.site_removed_restore), { actions.onRestoreElement(element) })
            }
        }
    }

    // Only what "Reset all" changes: a private tab leaves the saved settings alone (see TabManager.resetSite).
    val changed = desktopMode || info.hasSiteZoom || info.pageTheme != null || info.permissions.isNotEmpty() || info.privateSwitches ||
        (!info.isPrivate && (!adblockOnForSite || info.desktopByDefault || info.fingerprintExcepted || info.thirdPartyCookies || removedElements.isNotEmpty()))
    MonoButton(stringResource(R.string.site_reset_all), actions.onResetAll, Modifier.fillMaxWidth(), enabled = changed)
    if (info.isPrivate) Text(stringResource(R.string.site_reset_private), color = fg.copy(alpha = 0.6f), fontSize = 13.sp)
}

/** Under a switch of a private tab: it is kept for this private session only (in memory, never saved). */
@Composable
private fun PrivateNote() {
    Text(stringResource(R.string.site_private_session_only), color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f), fontSize = 12.sp)
}

@Composable
internal fun SectionDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text.uppercase(), color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f), fontSize = 11.sp,
        fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp,
    )
}

/** A label with − / value / + (percent); a null step is at its end of the range. */
@Composable
private fun StepRow(title: String, percent: Int, down: (() -> Unit)?, up: (() -> Unit)?) {
    val fg = MaterialTheme.colorScheme.onBackground
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = fg, fontSize = 15.sp, modifier = Modifier.weight(1f))
        MonoButton("−", { down?.invoke() }, enabled = down != null)
        Text(
            stringResource(R.string.text_size_value, percent), color = fg, fontSize = 15.sp, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        MonoButton("+", { up?.invoke() }, enabled = up != null)
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String?, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val fg = MaterialTheme.colorScheme.onBackground
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = fg.copy(alpha = if (enabled) 1f else 0.45f), fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, color = fg.copy(alpha = 0.6f), fontSize = 13.sp)
        }
        MonoSwitch(checked, { if (enabled) onToggle() })
    }
}

@Composable
private fun PermissionRow(decision: SitePermissionStore.Decision, onReset: (SitePermission) -> Unit) {
    val fg = MaterialTheme.colorScheme.onBackground
    val name = when (decision.permission) {
        SitePermission.CAMERA -> R.string.permission_camera
        SitePermission.MICROPHONE -> R.string.permission_microphone
        SitePermission.LOCATION -> R.string.permission_location
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(name), color = fg, fontSize = 15.sp)
            Text(
                stringResource(if (decision.allowed) R.string.site_permission_allowed else R.string.site_permission_blocked),
                color = fg.copy(alpha = 0.6f), fontSize = 13.sp,
            )
        }
        MonoButton(stringResource(R.string.site_permission_reset), { onReset(decision.permission) })
    }
}

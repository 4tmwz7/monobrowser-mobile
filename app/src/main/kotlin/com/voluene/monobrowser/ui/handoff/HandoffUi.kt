package com.voluene.monobrowser.ui.handoff

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.handoff.DevicesAction
import com.voluene.monobrowser.handoff.DevicesEntry
import com.voluene.monobrowser.handoff.PeerView
import com.voluene.monobrowser.handoff.TabSummary
import com.voluene.monobrowser.ui.browser.MenuEntry
import com.voluene.monobrowser.ui.common.ChoiceDialog
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoDialog
import com.voluene.monobrowser.ui.theme.MonoShape
import com.voluene.monobrowser.util.UrlUtils
import com.voluene.monobrowser.ui.theme.accent
import kotlinx.coroutines.launch

// ---- menu and palette rows ----

/** The string of a Devices row ("Send tab to %1$s" when one device is named, a picker row otherwise). */
fun devicesLabel(entry: DevicesEntry): Int {
    val named = entry.deviceName != null
    return when (entry.action) {
        DevicesAction.SEND -> if (named) R.string.handoff_send_to else R.string.handoff_send_pick
        DevicesAction.CONTINUE -> if (named) R.string.handoff_continue_from else R.string.handoff_continue_pick
        DevicesAction.SHARE -> if (named) R.string.handoff_share_with else R.string.handoff_share_pick
        DevicesAction.PAIR -> R.string.handoff_pair
        DevicesAction.STOP -> R.string.handoff_stop_shared
        DevicesAction.SETTINGS -> R.string.handoff_open_settings
    }
}

/** Search words of a Devices row for the palette (both languages, no diacritics). */
fun devicesKeywords(action: DevicesAction): String = when (action) {
    DevicesAction.SEND -> "wyslij karte urzadzenie telefon komputer send tab device handoff phone computer"
    DevicesAction.CONTINUE -> "kontynuuj z urzadzenia karty continue from device handoff tabs"
    DevicesAction.SHARE -> "udostepnij przestrzen na zywo wspolne przegladanie share workspace live co-browsing together"
    DevicesAction.PAIR -> "sparuj urzadzenie qr kod pair device scan code"
    DevicesAction.STOP -> "zatrzymaj wspolna przestrzen stop shared workspace live"
    DevicesAction.SETTINGS -> "urzadzenia ustawienia devices settings handoff"
}

fun devicesMenuEntry(entry: DevicesEntry, onClick: () -> Unit): MenuEntry =
    MenuEntry(devicesLabel(entry), args = listOfNotNull(entry.deviceName), onClick = onClick)

/** The device a row of a [DevicesEntry] without a name has to be picked from (the action it was for, and the tab it concerns). */
class DevicePick(val action: DevicesAction, val tabId: Long)

/** "Which device?" when several are reachable. */
@Composable
fun DevicePickerDialog(targets: List<PeerView>, onPick: (PeerView) -> Unit, onDismiss: () -> Unit) {
    ChoiceDialog(
        stringResource(R.string.handoff_pick_device), targets.map { it.id to it.name }, "",
        { id -> targets.firstOrNull { it.id == id }?.let(onPick) }, onDismiss,
    )
}

// ---- requests from other devices (drawn over everything) ----

/**
 * What other devices ask of this one, as dialogs: a pairing request (with the verification code to compare), a tab sent to
 * us, an invitation to a shared workspace; and the question before this device's own tab leaves with form values.
 * One at a time, in that order.
 */
@Composable
fun HandoffLayer(manager: TabManager) {
    val service = manager.handoff
    val state by service.state.collectAsState()
    val prompt by manager.handoffFormPrompt.collectAsState()
    val scheme = MaterialTheme.colorScheme
    val request = state.pairRequest
    val formPrompt = prompt
    val invite = state.invites.firstOrNull()
    val offer = state.offers.firstOrNull()
    when {
        request != null -> MonoDialog(null) {
            Text(stringResource(R.string.handoff_request_title, request.name), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.handoff_request_body, request.name, stringResource(if (request.platform == "android") R.string.handoff_platform_android else R.string.handoff_platform_desktop)),
                color = scheme.onBackground, fontSize = 14.sp, lineHeight = 20.sp,
            )
            Text(
                request.sas, color = scheme.onBackground, fontSize = 32.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MonoButton(stringResource(R.string.handoff_request_reject), { service.decidePairing(false) }, Modifier.weight(1f))
                MonoButton(stringResource(R.string.handoff_request_accept), { service.decidePairing(true) }, Modifier.weight(1f), inverted = true)
            }
        }
        formPrompt != null -> MonoDialog({ manager.handoffAnswerForms(null) }) {
            Text(stringResource(R.string.handoff_forms_title, formPrompt.fields.size), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.handoff_forms_body, formPrompt.fields.joinToString(", "), formPrompt.deviceName),
                color = scheme.onBackground, fontSize = 14.sp, lineHeight = 20.sp,
            )
            MonoButton(stringResource(R.string.handoff_forms_with), { manager.handoffAnswerForms(true) }, Modifier.fillMaxWidth(), inverted = true)
            MonoButton(stringResource(R.string.handoff_forms_without), { manager.handoffAnswerForms(false) }, Modifier.fillMaxWidth())
            MonoButton(stringResource(R.string.dialog_cancel), { manager.handoffAnswerForms(null) }, Modifier.fillMaxWidth())
        }
        invite != null -> MonoDialog({ service.resolveInvite(invite.sid, false) }) {
            Text(stringResource(R.string.handoff_invite_title), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.handoff_invite_body, invite.deviceName, invite.workspaceName),
                color = scheme.onBackground, fontSize = 14.sp, lineHeight = 20.sp,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MonoButton(stringResource(R.string.handoff_invite_decline), { service.resolveInvite(invite.sid, false) }, Modifier.weight(1f))
                MonoButton(stringResource(R.string.handoff_invite_accept), { service.resolveInvite(invite.sid, true) }, Modifier.weight(1f), inverted = true)
            }
        }
        offer != null -> MonoDialog({ service.resolveOffer(offer.rid, false) }) {
            Text(stringResource(R.string.handoff_offer_title, offer.deviceName), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(offer.tab.title.ifBlank { UrlUtils.shortUrlLabel(offer.tab.url) }, color = scheme.onBackground, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(UrlUtils.shortUrlLabel(offer.tab.url), color = scheme.onBackground.copy(alpha = 0.65f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MonoButton(stringResource(R.string.handoff_offer_dismiss), { service.resolveOffer(offer.rid, false) }, Modifier.weight(1f))
                MonoButton(stringResource(R.string.handoff_offer_open), { service.resolveOffer(offer.rid, true) }, Modifier.weight(1f), inverted = true)
            }
        }
    }
}

// ---- the live session ----

/**
 * The visible sign of a shared workspace (and of an invitation waiting for its answer): the device's name, "Follow" to
 * mirror that device's view, "Stop" to end it for both. Monochrome, square like the rest.
 */
@Composable
fun CobrowseChip(manager: TabManager, modifier: Modifier = Modifier) {
    val service = manager.handoff
    val state by service.state.collectAsState()
    val session = state.session
    val waiting = state.inviteSentTo
    if (session == null && waiting == null) return
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.background(scheme.background, MonoShape.medium).border(1.dp, scheme.outline, MonoShape.medium).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val label = when {
            session == null -> stringResource(R.string.handoff_chip_waiting, waiting.orEmpty())
            session.followedByPeer -> stringResource(R.string.handoff_chip_shared_followed, session.peerName)
            else -> stringResource(R.string.handoff_chip_shared, session.peerName)
        }
        Text(label, color = scheme.onBackground, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (session != null) {
            ChipButton(
                stringResource(if (session.following) R.string.handoff_chip_following else R.string.handoff_chip_follow, session.peerName),
                inverted = session.following,
            ) { service.setFollowing(!session.following) }
        }
        ChipButton(stringResource(R.string.handoff_chip_stop), inverted = false) { service.stopCobrowse() }
    }
}

@Composable
private fun ChipButton(text: String, inverted: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text, color = if (inverted) accent.on else scheme.onBackground, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 8.dp).background(if (inverted) accent.fill else scheme.background).clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
    )
}

// ---- continue from another device ----

/** The tabs open on a paired device, grouped by workspace; tapping one fetches it (without form values) and opens it here. */
@Composable
fun ContinueSheet(manager: TabManager, peerId: String, deviceName: String, onDismiss: () -> Unit) {
    val service = manager.handoff
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tabs by remember { mutableStateOf<List<TabSummary>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(peerId) {
        val list = service.remoteTabs(peerId)
        if (list == null) failed = true else tabs = list
    }
    MonoDialog(onDismiss) {
        Text(stringResource(R.string.handoff_continue_from, deviceName), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        val list = tabs
        when {
            failed -> Text(stringResource(R.string.handoff_continue_failed), color = scheme.onBackground, fontSize = 14.sp)
            list == null -> Text(stringResource(R.string.handoff_continue_loading), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 14.sp)
            list.isEmpty() -> Text(stringResource(R.string.handoff_continue_empty, deviceName), color = scheme.onBackground, fontSize = 14.sp)
            else -> Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                list.groupBy { it.ws }.forEach { (workspace, group) ->
                    Text(
                        workspace.uppercase(), color = scheme.onBackground.copy(alpha = 0.65f), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp, modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
                    )
                    group.forEach { tab ->
                        Column(
                            Modifier.fillMaxWidth().clickable(enabled = !busy) {
                                busy = true
                                scope.launch {
                                    val fetched = service.pull(peerId, tab.tid)
                                    if (fetched != null && manager.handoffOpen(fetched)) onDismiss()
                                    else {
                                        busy = false
                                        manager.showMessage(context.getString(R.string.handoff_continue_pull_failed, deviceName))
                                    }
                                }
                            }.padding(vertical = 8.dp),
                        ) {
                            Text(
                                tab.title.ifBlank { UrlUtils.shortUrlLabel(tab.url) }, color = scheme.onBackground, fontSize = 15.sp,
                                fontWeight = if (tab.active) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(UrlUtils.shortUrlLabel(tab.url), color = scheme.onBackground.copy(alpha = 0.65f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        MonoButton(stringResource(R.string.action_close), onDismiss, Modifier.fillMaxWidth())
    }
}

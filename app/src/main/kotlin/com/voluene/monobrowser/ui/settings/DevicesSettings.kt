package com.voluene.monobrowser.ui.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.handoff.HandoffService
import com.voluene.monobrowser.handoff.Pairing
import com.voluene.monobrowser.handoff.PeerState
import com.voluene.monobrowser.handoff.PeerView
import com.voluene.monobrowser.ui.common.ConfirmDialog
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoDialog
import com.voluene.monobrowser.ui.common.MonoTextField
import com.voluene.monobrowser.ui.common.TextInputDialog
import com.voluene.monobrowser.ui.handoff.QrCodeView
import com.voluene.monobrowser.ui.handoff.QrScanner
import com.voluene.monobrowser.ui.handoff.cameraGranted
import com.voluene.monobrowser.ui.theme.MonoShape
import kotlinx.coroutines.delay
import java.util.Locale

// ---- rows of Settings -> Devices ----

@Composable
internal fun DevicesEnableRow(env: SettingsEnv) {
    val service = env.manager.handoff
    val state by service.state.collectAsState()
    SwitchRow(stringResource(R.string.handoff_enable), stringResource(R.string.handoff_enable_hint), state.enabled) { on -> service.setEnabled(on) }
}

@Composable
internal fun DevicesNameRow(env: SettingsEnv) {
    val state by env.manager.handoff.state.collectAsState()
    SettingRow(stringResource(R.string.handoff_name), state.deviceName.ifBlank { stringResource(R.string.handoff_name_hint) }, onClick = { env.showDialog("deviceName") })
}

@Composable
internal fun DevicesPairRow(env: SettingsEnv) {
    val state by env.manager.handoff.state.collectAsState()
    SettingRow(
        stringResource(R.string.handoff_pair), stringResource(if (state.enabled) R.string.handoff_pair_hint else R.string.handoff_pair_off),
        enabled = state.enabled, onClick = { env.open(Page.Pairing) },
    )
}

@Composable
internal fun DevicesListRows(env: SettingsEnv) {
    val state by env.manager.handoff.state.collectAsState()
    if (!state.enabled) return
    Section(stringResource(R.string.handoff_devices_section))
    if (state.peers.isEmpty() && LocalSettingsQuery.current.isBlank()) {
        Text(
            stringResource(R.string.handoff_devices_empty), color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
            fontSize = 14.sp, modifier = Modifier.padding(16.dp),
        )
    }
    state.peers.forEach { peer ->
        SettingRow(peer.name, "${platformLabel(peer.platform)}  ·  ${statusLabel(peer.state)}", onClick = { env.showDevice(peer.id) })
    }
}

@Composable
private fun platformLabel(platform: String?): String = when (platform) {
    "android" -> stringResource(R.string.handoff_platform_android)
    else -> stringResource(R.string.handoff_platform_desktop)
}

@Composable
internal fun statusLabel(state: PeerState): String = stringResource(
    when (state) {
        PeerState.ONLINE -> R.string.handoff_status_online
        PeerState.FOUND -> R.string.handoff_status_found
        PeerState.CONNECTING -> R.string.handoff_status_connecting
        PeerState.OFFLINE -> R.string.handoff_status_offline
    },
)

// ---- dialogs ----

@Composable
internal fun DeviceNameDialog(service: HandoffService, onDismiss: () -> Unit) {
    val state by service.state.collectAsState()
    TextInputDialog(
        stringResource(R.string.handoff_name_field), state.deviceName, stringResource(R.string.handoff_name_field), stringResource(R.string.dialog_ok),
        { service.rename(it) }, onDismiss,
    )
}

/** What a tap on a paired device offers: rename it or forget it (with a confirmation). */
@Composable
internal fun DeviceDialogs(service: HandoffService, id: String, onDismiss: () -> Unit) {
    val state by service.state.collectAsState()
    val peer: PeerView? = state.peers.firstOrNull { it.id == id }
    var step by remember { mutableIntStateOf(0) }
    if (peer == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val scheme = MaterialTheme.colorScheme
    when (step) {
        0 -> MonoDialog(onDismiss) {
            Text(peer.name, color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("${platformLabel(peer.platform)}  ·  ${statusLabel(peer.state)}", color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 14.sp)
            MonoButton(stringResource(R.string.handoff_rename), { step = 1 }, Modifier.fillMaxWidth())
            MonoButton(stringResource(R.string.handoff_forget), { step = 2 }, Modifier.fillMaxWidth())
            MonoButton(stringResource(R.string.action_close), onDismiss, Modifier.fillMaxWidth(), inverted = true)
        }
        1 -> TextInputDialog(
            stringResource(R.string.handoff_rename_title), peer.name, stringResource(R.string.handoff_name_field), stringResource(R.string.dialog_ok),
            { service.renameDevice(id, it.trim()) }, onDismiss,
        )
        else -> ConfirmDialog(
            stringResource(R.string.handoff_forget_title, peer.name), stringResource(R.string.handoff_forget_message), stringResource(R.string.handoff_forget),
            { service.forgetDevice(id) }, onDismiss,
        )
    }
}

// ---- pairing ----

private const val MODE_SHOW = 0
private const val MODE_SCAN = 1
private const val MODE_ENTER = 2

/**
 * Pairing, three ways to the same result: show a QR code (and the same code as text) for the other device, scan the other
 * device's QR code with the camera, or type the code shown there. The pairing window is open only while this page is.
 */
@Composable
internal fun PairingPage(manager: TabManager, onBack: () -> Unit) {
    val service = manager.handoff
    val state by service.state.collectAsState()
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    var mode by rememberSaveable { mutableIntStateOf(MODE_SHOW) }
    var code by rememberSaveable { mutableStateOf("") }
    var cameraOk by remember { mutableStateOf(cameraGranted(context)) }
    var cameraFailed by remember { mutableStateOf(false) }
    var scanned by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            service.cancelPairing()
            service.dismissPairingOutcome()
        }
    }
    // The code of "show" mode: opened when the mode is chosen, never reopened by itself (it expires after five minutes).
    var seenCode by remember(mode) { mutableStateOf(false) }
    LaunchedEffect(mode, state.enabled) {
        if (state.enabled && mode == MODE_SHOW && state.pairing == null && state.pairingProgress == null) service.openPairing()
        if (mode != MODE_SHOW) service.cancelPairing()
    }
    LaunchedEffect(state.pairing) { if (state.pairing != null) seenCode = true }
    // Camera permission, asked when the scanner is first chosen (a refusal leaves the other two ways).
    LaunchedEffect(mode) {
        if (mode == MODE_SCAN && !cameraOk && !cameraFailed) {
            val host = manager.host
            if (host == null) cameraFailed = true
            else host.requestPermissions(listOf(android.Manifest.permission.CAMERA)) { granted ->
                cameraOk = granted[android.Manifest.permission.CAMERA] == true
                cameraFailed = !cameraOk
            }
        }
    }
    // A failed pairing lets the scanner read again.
    LaunchedEffect(state.pairingOutcome) { if (state.pairingOutcome?.ok == false) scanned = false }

    SubPage(stringResource(R.string.handoff_pair_title), onBack) {
        if (!state.enabled) {
            Text(stringResource(R.string.handoff_pair_off), color = scheme.onBackground, modifier = Modifier.padding(16.dp))
            return@SubPage
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.handoff_pair_show), { mode = MODE_SHOW }, Modifier.weight(1f), inverted = mode == MODE_SHOW, horizontalPadding = 8.dp)
            MonoButton(stringResource(R.string.handoff_pair_scan), { mode = MODE_SCAN }, Modifier.weight(1f), inverted = mode == MODE_SCAN, horizontalPadding = 8.dp)
            MonoButton(stringResource(R.string.handoff_pair_enter), { mode = MODE_ENTER }, Modifier.weight(1f), inverted = mode == MODE_ENTER, horizontalPadding = 8.dp)
        }
        val progress = state.pairingProgress
        val outcome = state.pairingOutcome
        when {
            progress != null -> PairingProgressBlock(progress.sas, progress.deviceName)
            outcome != null -> PairingOutcomeBlock(outcome.ok, outcome.deviceName, outcome.message, onDone = { service.dismissPairingOutcome(); if (outcome.ok) onBack() })
        }
        if (progress == null && outcome?.ok != true) {
            when (mode) {
                MODE_SHOW -> ShowCodeBlock(state.pairing, expired = seenCode && state.pairing == null && outcome == null, onNew = { service.openPairing() }, onCancel = {
                    service.cancelPairing()
                    onBack()
                })
                MODE_SCAN -> ScanBlock(cameraOk, cameraFailed, scanned) { text ->
                    scanned = true
                    service.pairUri(text)
                }
                else -> EnterBlock(code, { code = it }, onPair = { service.pairCode(code) })
            }
        }
    }
}

@Composable
private fun ShowCodeBlock(pairing: com.voluene.monobrowser.handoff.PairingUi?, expired: Boolean, onNew: () -> Unit, onCancel: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.handoff_pair_show_hint), color = scheme.onBackground.copy(alpha = 0.75f), fontSize = 14.sp, lineHeight = 20.sp)
        if (pairing != null) {
            QrCodeView(pairing.uri, Modifier.widthIn(max = 280.dp).fillMaxWidth().border(1.dp, scheme.outline, MonoShape.small))
            Text(
                stringResource(R.string.handoff_pair_code, pairing.code), color = scheme.onBackground, fontSize = 22.sp,
                fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            )
            val now by produceState(System.currentTimeMillis()) { while (true) { delay(1000); value = System.currentTimeMillis() } }
            val left = ((pairing.expiresAt - now) / 1000).coerceAtLeast(0)
            Text(
                stringResource(R.string.handoff_pair_expires, String.format(Locale.ROOT, "%d:%02d", left / 60, left % 60)),
                color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp,
            )
        } else if (expired) {
            Text(stringResource(R.string.handoff_pair_expired), color = scheme.onBackground, fontSize = 14.sp)
            MonoButton(stringResource(R.string.handoff_pair_new_code), onNew, Modifier.fillMaxWidth(), inverted = true)
        }
        MonoButton(stringResource(R.string.dialog_cancel), onCancel, Modifier.fillMaxWidth())
    }
}

@Composable
private fun ScanBlock(cameraOk: Boolean, cameraFailed: Boolean, scanned: Boolean, onFound: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var failed by remember { mutableStateOf(cameraFailed) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.handoff_pair_scan_hint), color = scheme.onBackground.copy(alpha = 0.75f), fontSize = 14.sp, lineHeight = 20.sp)
        if (cameraOk && !scanned && !failed) {
            QrScanner(onFound, { failed = true }, Modifier.fillMaxWidth().aspectRatio(1f).border(1.dp, scheme.outline, MonoShape.small))
        } else if (failed || cameraFailed) {
            Text(stringResource(R.string.handoff_pair_camera_unavailable), color = scheme.onBackground, fontSize = 14.sp)
        }
    }
}

@Composable
private fun EnterBlock(code: String, onChange: (String) -> Unit, onPair: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val valid = Pairing.normalizeCode(code) != null
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.handoff_pair_enter_hint), color = scheme.onBackground.copy(alpha = 0.75f), fontSize = 14.sp, lineHeight = 20.sp)
        MonoTextField(code, { onChange(it.uppercase()) }, stringResource(R.string.handoff_pair_code_field), onDone = { if (valid) onPair() })
        MonoButton(stringResource(R.string.handoff_pair_go), onPair, Modifier.fillMaxWidth(), inverted = true, enabled = valid)
    }
}

@Composable
private fun PairingProgressBlock(sas: String?, deviceName: String?) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (sas == null) {
            Text(stringResource(R.string.handoff_status_connecting), color = scheme.onBackground, fontSize = 16.sp)
        } else {
            Text(stringResource(R.string.handoff_pair_verify), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp)
            Text(sas, color = scheme.onBackground, fontSize = 32.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center)
            Text(
                if (deviceName != null) stringResource(R.string.handoff_pair_waiting, deviceName) else stringResource(R.string.handoff_pair_waiting_other),
                color = scheme.onBackground, fontSize = 14.sp, textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PairingOutcomeBlock(ok: Boolean, deviceName: String?, message: String?, onDone: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val text = when {
            ok -> stringResource(R.string.handoff_pair_done, deviceName.orEmpty())
            message == "bad-code" -> stringResource(R.string.handoff_pair_bad_code)
            message == "disabled" -> stringResource(R.string.handoff_pair_off)
            message?.contains("declined") == true -> stringResource(R.string.handoff_pair_declined)
            else -> stringResource(R.string.handoff_pair_failed)
        }
        Text(text, color = scheme.onBackground, fontSize = 15.sp, lineHeight = 21.sp)
        // The technical cause of a generic failure (timeout, refused connection, handshake), so it can be reported.
        if (!ok && message != null && message != "bad-code" && message != "disabled" && !message.contains("declined")) {
            Text(stringResource(R.string.handoff_pair_failed_detail, message), color = scheme.onBackground.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 16.sp)
        }
        MonoButton(stringResource(R.string.dialog_ok), onDone, Modifier.fillMaxWidth(), inverted = ok)
    }
}

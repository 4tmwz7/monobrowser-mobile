package com.voluene.monobrowser.ui.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoCheckbox
import com.voluene.monobrowser.ui.common.MonoDialog

/**
 * Covers the whole browser while private tabs are locked and a private tab is on screen (the address bar would show
 * its URL). The system prompt (biometrics / screen lock) opens by itself once; the button asks again. Back leaves to
 * normal tabs (never to the private page). [compact]: the picture-in-picture window (no prompt, no buttons).
 * [noScreenLock]: Android 8-9 gave no screen to confirm the lock with - explained, with a way to the settings.
 */
@Composable
fun PrivateLockPane(
    onUnlock: () -> Unit,
    onNormalTabs: () -> Unit,
    compact: Boolean = false,
    noScreenLock: Boolean = false,
    onScreenLockSettings: () -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    LaunchedEffect(compact) { if (!compact) onUnlock() }
    BackHandler(enabled = !compact) { onNormalTabs() }
    if (compact) {
        Box(
            Modifier.fillMaxSize().background(scheme.onBackground)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Lock, contentDescription = stringResource(R.string.private_locked_title), tint = scheme.background, modifier = Modifier.size(32.dp)) }
        return
    }
    Column(
        Modifier.fillMaxSize().background(scheme.onBackground)
            // Touches never reach the page or the bar below.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 420.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Lock, contentDescription = null, tint = scheme.background, modifier = Modifier.size(40.dp))
            Text(stringResource(R.string.private_locked_title), color = scheme.background, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.private_locked_hint), color = scheme.background.copy(alpha = 0.75f), fontSize = 14.sp)
            if (noScreenLock) {
                Text(stringResource(R.string.private_locked_no_screen_lock), color = scheme.background, fontSize = 14.sp, lineHeight = 20.sp)
                MonoButton(stringResource(R.string.private_locked_screen_lock_settings), onScreenLockSettings, Modifier.fillMaxWidth())
            }
            // Inverted against the dark private surface: a light button.
            MonoButton(stringResource(R.string.private_unlock), onUnlock, Modifier.fillMaxWidth().padding(top = 8.dp))
            MonoButton(stringResource(R.string.private_locked_normal_tabs), onNormalTabs, Modifier.fillMaxWidth(), inverted = true)
        }
    }
}

/**
 * The first private tab of a private session on a WebView without profiles: cookies and site storage are shared with
 * normal tabs there. Offers the "delete everything when the last private tab closes" option right here.
 */
@Composable
fun PrivateSharedDataDialog(clearShared: Boolean, onClearShared: (Boolean) -> Unit, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    MonoDialog(onDismiss) {
        Text(stringResource(R.string.private_shared_title), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.private_shared_text), color = scheme.onBackground, fontSize = 14.sp, lineHeight = 20.sp)
        MonoCheckbox(clearShared, stringResource(R.string.settings_private_clear_shared), onClearShared)
        Text(stringResource(R.string.settings_private_clear_shared_hint), color = scheme.onBackground.copy(alpha = 0.65f), fontSize = 12.sp, lineHeight = 17.sp)
        MonoButton(stringResource(R.string.dialog_ok), onDismiss, Modifier.fillMaxWidth(), inverted = true)
    }
}

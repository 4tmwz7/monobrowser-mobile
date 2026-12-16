package com.voluene.monobrowser.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.settings.BarGesture
import com.voluene.monobrowser.settings.GestureAction
import com.voluene.monobrowser.settings.GestureBindings
import com.voluene.monobrowser.settings.GesturePreset
import com.voluene.monobrowser.ui.common.ChoiceDialog

internal fun gestureActionName(action: GestureAction): Int = when (action) {
    GestureAction.NONE -> R.string.gesture_action_none
    GestureAction.TAB_SIDEBAR -> R.string.gesture_action_tab_sidebar
    GestureAction.NEW_TAB -> R.string.gesture_action_new_tab
    GestureAction.PREVIOUS_USED_TAB -> R.string.gesture_action_previous_used_tab
    GestureAction.NEIGHBOUR_TABS -> R.string.gesture_action_neighbour_tabs
    GestureAction.TAB_GRID -> R.string.gesture_action_tab_grid
    GestureAction.BACK -> R.string.gesture_action_back
    GestureAction.FORWARD -> R.string.gesture_action_forward
    GestureAction.RELOAD -> R.string.gesture_action_reload
    GestureAction.CLOSE_TAB -> R.string.gesture_action_close_tab
}

private fun presetName(preset: GesturePreset): Int = when (preset) {
    GesturePreset.NEW -> R.string.gestures_preset_new
    GesturePreset.CLASSIC -> R.string.gestures_preset_classic
    GesturePreset.CUSTOM -> R.string.gestures_preset_custom
}

private fun gestureName(gesture: BarGesture): Int = when (gesture) {
    BarGesture.SWIPE_RIGHT -> R.string.gestures_swipe_right
    BarGesture.SWIPE_LEFT -> R.string.gestures_swipe_left
    BarGesture.SWIPE_UP -> R.string.gestures_swipe_up
}

/** Settings -> Address bar gestures: a ready-made set (new / classic) or one action per swipe. */
@Composable
internal fun GesturesPage(manager: TabManager, onBack: () -> Unit) {
    val settings by manager.settings.collectAsState()
    val bindings = GestureBindings.resolve(settings)
    var presetDialog by remember { mutableStateOf(false) }
    var pickFor by remember { mutableStateOf<BarGesture?>(null) }
    SubPage(stringResource(R.string.gestures_title), onBack) {
        Text(
            stringResource(R.string.gestures_hint), color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f),
            fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        SettingRow(stringResource(R.string.gestures_preset), stringResource(presetName(settings.gesturePreset)), onClick = { presetDialog = true })
        Text(
            stringResource(R.string.settings2_gesture_presets_hint), color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f),
            fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        BarGesture.entries.forEach { gesture ->
            SettingRow(
                stringResource(gestureName(gesture)), stringResource(gestureActionName(bindings.getValue(gesture))),
                onClick = { pickFor = gesture },
            )
        }
    }
    if (presetDialog) {
        // CUSTOM is not offered: it is what the swipes below become once they are assigned one by one.
        val options = listOf(GesturePreset.NEW, GesturePreset.CLASSIC).map { it to stringResource(presetName(it)) } +
            if (settings.gesturePreset == GesturePreset.CUSTOM) listOf(GesturePreset.CUSTOM to stringResource(presetName(GesturePreset.CUSTOM))) else emptyList()
        ChoiceDialog(
            stringResource(R.string.gestures_preset), options, settings.gesturePreset,
            { chosen -> manager.updateSettings { GestureBindings.apply(it, chosen) } },
            { presetDialog = false },
        )
    }
    pickFor?.let { gesture ->
        ChoiceDialog(
            stringResource(R.string.gestures_pick_action), GestureBindings.allowed(gesture).map { it to stringResource(gestureActionName(it)) }, bindings.getValue(gesture),
            { chosen -> manager.updateSettings { GestureBindings.assign(it, gesture, chosen) } },
            { pickFor = null },
        )
    }
}

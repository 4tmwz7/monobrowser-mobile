package com.voluene.monobrowser.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.BarGesture
import com.voluene.monobrowser.settings.GestureAction
import com.voluene.monobrowser.settings.GestureBindings
import com.voluene.monobrowser.settings.GesturePreset
import com.voluene.monobrowser.ui.common.isTop
import com.voluene.monobrowser.ui.common.rememberWindowClass
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.MonoShape

/** A static gesture or shortcut: a glyph, what to do, what happens. */
private data class Tip(val glyph: String, val title: Int, val text: Int, val icon: ImageVector? = null)

/** Gestures and shortcuts that do not depend on the chosen bar gestures. */
private val GENERAL_TIPS = listOf(
    Tip("+", R.string.tip_counter, R.string.tip_counter_text),
    Tip("←", R.string.tip_back_hold, R.string.tip_back_hold_text),
    Tip("…", R.string.tip_address_hold, R.string.tip_address_hold_text),
    Tip("", R.string.tip_lock, R.string.tip_lock_text, Icons.Filled.Lock),
    Tip("↗", R.string.tip_link_hold, R.string.tip_link_hold_text),
    Tip("×", R.string.tip_swipe_tab, R.string.tip_swipe_tab_text),
    Tip("↩", R.string.tip_back, R.string.tip_back_text),
    Tip("↓", R.string.tip_pull, R.string.tip_pull_text),
)

private fun directionTitle(d: TipDirection): Int = when (d) {
    TipDirection.RIGHT -> R.string.gt_right
    TipDirection.LEFT -> R.string.gt_left
    TipDirection.UP -> R.string.gt_up
    TipDirection.DOWN -> R.string.gt_down
}

private fun actionText(a: GestureAction): Int = when (a) {
    GestureAction.NONE -> R.string.gt_act_none
    GestureAction.TAB_SIDEBAR -> R.string.gt_act_sidebar
    GestureAction.NEW_TAB -> R.string.gt_act_new_tab
    GestureAction.PREVIOUS_USED_TAB -> R.string.gt_act_previous
    GestureAction.NEIGHBOUR_TABS -> R.string.gt_act_neighbour
    GestureAction.TAB_GRID -> R.string.gt_act_grid
    GestureAction.BACK -> R.string.gt_act_back
    GestureAction.FORWARD -> R.string.gt_act_forward
    GestureAction.RELOAD -> R.string.gt_act_reload
    GestureAction.CLOSE_TAB -> R.string.gt_act_close
}

/**
 * The app's gestures and shortcuts (onboarding and Settings -> About). The swipes of the address bar are described
 * according to [settings] (the bar's gesture assignments; null = the default NEW set), and mirrored when the bar is on
 * top. [general] = false leaves the other gestures out; [bars] = false leaves the bar swipes out, [highlight] dims every bar swipe but that one (the gesture demo).
 */
@Composable
fun GestureTips(modifier: Modifier = Modifier, settings: AppSettings? = null, bars: Boolean = true, general: Boolean = true, highlight: Int? = null) {
    val window = rememberWindowClass()
    val barAtTop = (settings?.toolbarPosition ?: com.voluene.monobrowser.settings.ToolbarPosition.AUTO).isTop(window)
    val map = if (settings != null) GestureBindings.resolve(settings) else GestureBindings.preset(GesturePreset.NEW)
    val barTips = if (bars) GestureTipsLogic.barTips(map, barAtTop) else emptyList()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        barTips.forEachIndexed { i, tip ->
            val dim = highlight != null && highlight != i
            TipRow(tip.direction.glyph, null, stringResource(directionTitle(tip.direction)), stringResource(actionText(tip.action)), Modifier.alpha(if (dim) 0.45f else 1f))
        }
        // No tab counter to long-press where the swipe replaced it (the onboarding's case without settings: the NEW set).
        val counter = settings?.let { com.voluene.monobrowser.settings.BarItem.TABS in it.shownBarLayout } ?: false
        if (general) GENERAL_TIPS.filter { counter || it.title != R.string.tip_counter }.forEach { tip -> TipRow(tip.glyph, tip.icon, stringResource(tip.title), stringResource(tip.text)) }
    }
}

@Composable
private fun TipRow(glyph: String, icon: ImageVector?, title: String, text: String, modifier: Modifier = Modifier) {
    val fg = MaterialTheme.colorScheme.onBackground
    val tokens = LocalUiTokens.current
    val box = Modifier.size(32.dp).clearAndSetSemantics {}.then(
        if (tokens.dividers) Modifier.border(1.dp, fg, MonoShape.small) else Modifier.background(fg.copy(alpha = 0.1f), MonoShape.small),
    )
    Row(modifier, verticalAlignment = Alignment.Top) {
        Box(box, contentAlignment = Alignment.Center) {
            if (icon != null) Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
            else Text(glyph, color = fg, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.padding(start = 14.dp).fillMaxWidth()) {
            Text(title, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(text, color = fg.copy(alpha = 0.7f), fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

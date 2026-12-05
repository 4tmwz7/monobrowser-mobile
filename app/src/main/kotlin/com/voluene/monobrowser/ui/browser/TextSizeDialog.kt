package com.voluene.monobrowser.ui.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.SiteZoom
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoDialog

/** Next/previous step of [AppSettings.TEXT_ZOOM_STEPS] from [current] (which may be between steps). */
fun textZoomStep(current: Int, up: Boolean): Int {
    val steps = AppSettings.TEXT_ZOOM_STEPS
    return if (up) steps.firstOrNull { it > current } ?: steps.last() else steps.lastOrNull { it < current } ?: steps.first()
}

/** Next/previous step of [SiteZoom.PAGE_ZOOM_STEPS] from [current] (which may be between steps). */
fun pageZoomStep(current: Int, up: Boolean): Int {
    val steps = SiteZoom.PAGE_ZOOM_STEPS
    // A value beyond the steps (imported from a backup: 25..300) stays put in that direction instead of jumping back.
    return if (up) steps.firstOrNull { it > current } ?: maxOf(current, steps.last())
    else steps.lastOrNull { it < current } ?: minOf(current, steps.first())
}

/**
 * Page text size: A- / value / A+, a sample line and Reset. With a [site] it is that site's size (remembered for it,
 * Reset = back to [defaultZoom]); without one the default of every page (applies to every tab right away).
 */
@Composable
fun TextSizeDialog(zoom: Int, onChange: (Int) -> Unit, onDismiss: () -> Unit, site: String? = null, defaultZoom: Int = 100) {
    val scheme = MaterialTheme.colorScheme
    val steps = AppSettings.TEXT_ZOOM_STEPS
    val resetTo = if (site != null) defaultZoom else 100
    MonoDialog(onDismiss) {
        Text(stringResource(R.string.settings_text_size), color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        if (site != null) {
            Text(stringResource(R.string.text_size_for_site, site.removePrefix("www.")), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            MonoButton("A−", { onChange(textZoomStep(zoom, up = false)) }, enabled = zoom > steps.first())
            Text(
                stringResource(R.string.text_size_value, zoom), color = scheme.onBackground, fontSize = 20.sp,
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
            )
            MonoButton("A+", { onChange(textZoomStep(zoom, up = true)) }, enabled = zoom < steps.last())
        }
        Text(stringResource(R.string.text_size_sample), color = scheme.onBackground, fontSize = (16f * zoom / 100f).sp, lineHeight = (22f * zoom / 100f).sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.text_size_reset), { onChange(resetTo) }, Modifier.weight(1f), enabled = zoom != resetTo)
            MonoButton(stringResource(R.string.dialog_ok), onDismiss, Modifier.weight(1f), inverted = true)
        }
    }
}

package com.voluene.monobrowser.ui.common

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.settings.AppPalette
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.Palettes
import com.voluene.monobrowser.settings.ThemeMode
import com.voluene.monobrowser.settings.Themes
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.MonoShape
import com.voluene.monobrowser.ui.theme.accent
import com.voluene.monobrowser.ui.theme.dynamicThemeProvider
import com.voluene.monobrowser.ui.theme.hexColor

/** The palette [settings] show on this device; null while a ready-made or custom theme brings its own colours. */
fun shownPalette(settings: AppSettings, sdkInt: Int): AppPalette? =
    if (Themes.usesPalette(settings.themeId, settings.customTheme)) Palettes.effective(settings.appPalette, sdkInt) else null

fun paletteName(palette: AppPalette): Int = when (palette) {
    AppPalette.MONO -> R.string.palette_mono
    AppPalette.DYNAMIC -> R.string.palette_dynamic
    AppPalette.BLUE -> R.string.palette_blue
    AppPalette.GREEN -> R.string.palette_green
    AppPalette.PURPLE -> R.string.palette_purple
    AppPalette.ORANGE -> R.string.palette_orange
    AppPalette.ROSE -> R.string.palette_rose
}

/** Swatches of the palettes this device offers, in the colours they have in [mode]: accent and background halves. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PalettePicker(selected: AppPalette?, mode: ThemeMode, onSelect: (AppPalette) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val material = LocalUiTokens.current.isMaterial
    val dynamic = dynamicThemeProvider(LocalContext.current)
    val systemDark = isSystemInDarkTheme()
    val ring = if (material) CircleShape else MonoShape.medium
    val swatch = if (material) CircleShape else MonoShape.small
    FlowRow(modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Palettes.available(Build.VERSION.SDK_INT).forEach { palette ->
            val colors = Themes.resolve(Themes.DEFAULT_ID, mode, systemDark, null, palette, dynamic)
            val chosen = palette == selected
            Column(
                Modifier.width(88.dp).clip(MonoShape.medium).selectable(chosen, role = Role.RadioButton) { onSelect(palette) }.handCursor().padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The ring of the selected one stands off the swatch, so it shows on any colour.
                Box(Modifier.size(52.dp).border(3.dp, if (chosen) accent.fill else Color.Transparent, ring).padding(6.dp)) {
                    Row(Modifier.size(40.dp).clip(swatch).border(1.dp, scheme.outline, swatch)) {
                        Box(Modifier.width(20.dp).fillMaxHeight().background(hexColor(colors.primary)))
                        Box(Modifier.width(20.dp).fillMaxHeight().background(hexColor(colors.background)))
                    }
                }
                Text(
                    stringResource(paletteName(palette)), color = scheme.onBackground, fontSize = 12.sp, lineHeight = 15.sp,
                    fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal, textAlign = TextAlign.Center, maxLines = 1, softWrap = false,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

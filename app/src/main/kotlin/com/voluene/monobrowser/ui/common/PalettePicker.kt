package com.voluene.monobrowser.ui.common

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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

/**
 * Swatches of the palettes this device offers, in the colours they have in [mode]: accent and background halves.
 * [extra] adds swatches after them ([ColourSwatch], [MoreSwatch]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PalettePicker(
    selected: AppPalette?, mode: ThemeMode, onSelect: (AppPalette) -> Unit, modifier: Modifier = Modifier,
    extra: @Composable () -> Unit = {},
) {
    val dynamic = dynamicThemeProvider(LocalContext.current)
    val systemDark = isSystemInDarkTheme()
    FlowRow(modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Palettes.available(Build.VERSION.SDK_INT).forEach { palette ->
            val colors = Themes.resolve(Themes.DEFAULT_ID, mode, systemDark, null, palette, dynamic)
            ColourSwatch(stringResource(paletteName(palette)), palette == selected, colors.primary, colors.background) { onSelect(palette) }
        }
        extra()
    }
}

/** One choice of the picker, split into the [accentHex] and [backgroundHex] it stands for. */
@Composable
fun ColourSwatch(label: String, chosen: Boolean, accentHex: String, backgroundHex: String, onClick: () -> Unit) {
    val outline = MaterialTheme.colorScheme.outline
    val shape = swatchShape()
    PickerSwatch(label, chosen, Modifier.selectable(chosen, role = Role.RadioButton, onClick = onClick)) {
        Row(Modifier.size(40.dp).clip(shape).border(1.dp, outline, shape)) {
            Box(Modifier.width(20.dp).fillMaxHeight().background(hexColor(accentHex)))
            Box(Modifier.width(20.dp).fillMaxHeight().background(hexColor(backgroundHex)))
        }
    }
}

/** The last entry of the picker: not a choice, it leads to the other themes. */
@Composable
fun MoreSwatch(label: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    PickerSwatch(label, false, Modifier.clickable(role = Role.Button, onClick = onClick)) {
        Box(Modifier.size(40.dp).border(1.dp, scheme.outline, swatchShape()), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = scheme.onBackground, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun swatchShape(): Shape = if (LocalUiTokens.current.isMaterial) CircleShape else MonoShape.small

@Composable
private fun PickerSwatch(label: String, chosen: Boolean, action: Modifier, face: @Composable () -> Unit) {
    val ring = if (LocalUiTokens.current.isMaterial) CircleShape else MonoShape.medium
    Column(
        Modifier.width(88.dp).clip(MonoShape.medium).then(action).handCursor().padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The ring of the selected one stands off the swatch, so it shows on any colour.
        Box(Modifier.size(52.dp).border(3.dp, if (chosen) accent.fill else Color.Transparent, ring).padding(6.dp)) { face() }
        Text(
            label, color = MaterialTheme.colorScheme.onBackground, fontSize = 12.sp, lineHeight = 15.sp,
            fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal, textAlign = TextAlign.Center, maxLines = 2,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

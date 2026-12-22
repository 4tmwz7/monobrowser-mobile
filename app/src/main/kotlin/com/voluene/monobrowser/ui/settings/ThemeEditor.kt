package com.voluene.monobrowser.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.browser.TabManager
import com.voluene.monobrowser.settings.ContrastPair
import com.voluene.monobrowser.settings.CustomTheme
import com.voluene.monobrowser.settings.CustomThemes
import com.voluene.monobrowser.settings.Hsv
import com.voluene.monobrowser.settings.ThemeToken
import com.voluene.monobrowser.settings.Themes
import com.voluene.monobrowser.ui.common.HairLine
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.theme.MonoShape
import com.voluene.monobrowser.ui.theme.hexColor
import com.voluene.monobrowser.ui.theme.themeTokens

/** Settings → Appearance → Color theme → Custom: hex fields, a compact HSV picker, a live preview and contrast warnings. */
@Composable
internal fun ThemeEditorPage(manager: TabManager, onBack: () -> Unit) {
    val settings by manager.settings.collectAsState()
    val scheme = MaterialTheme.colorScheme
    val systemDark = isSystemInDarkTheme()
    // The colours in use: the stored custom theme, or (if another theme got selected meanwhile) that theme's colours.
    val context = androidx.compose.ui.platform.LocalContext.current
    val current = CustomThemes.fromTokens(themeTokens(context, settings, systemDark))
    var selected by remember { mutableStateOf<ThemeToken?>(null) }
    fun change(token: ThemeToken, hex: String) {
        manager.updateSettings { s ->
            val base = CustomThemes.fromTokens(themeTokens(context, s, systemDark))
            s.copy(themeId = CustomThemes.ID, customTheme = base.with(token, hex))
        }
    }
    SubPage(stringResource(R.string.theme_editor_title), onBack) {
        Text(stringResource(R.string.theme_editor_hint), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.padding(16.dp))
        ThemePreview(current, Modifier.padding(horizontal = 16.dp))
        val warnings = CustomThemes.warnings(current)
        warnings.forEach { w ->
            Text(
                stringResource(
                    when (w.pair) {
                        ContrastPair.TEXT_ON_BG -> R.string.theme_warn_text_bg
                        ContrastPair.TEXT_ON_ACCENT -> R.string.theme_warn_text_accent
                        ContrastPair.MUTED_ON_BG -> R.string.theme_warn_muted_bg
                    },
                    w.ratio,
                ),
                color = scheme.onBackground, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).fillMaxWidth()
                    .border(1.dp, scheme.outline, MonoShape.small).padding(10.dp),
            )
        }
        Box(Modifier.height(8.dp))
        ThemeToken.entries.forEach { token ->
            val value = current[token]
            HairLine()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(36.dp).clip(MonoShape.small).background(hexColor(value))
                        .border(if (selected == token) 3.dp else 1.dp, scheme.outline, MonoShape.small)
                        .clickable { selected = if (selected == token) null else token },
                )
                Text(
                    stringResource(tokenName(token)), color = scheme.onBackground, fontSize = 15.sp,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp).clickable { selected = if (selected == token) null else token },
                )
                HexField(value) { change(token, it) }
            }
            if (selected == token) HsvPicker(value) { change(token, it) }
        }
        HairLine()
        Box(Modifier.padding(16.dp)) {
            MonoButton(stringResource(R.string.theme_reset), {
                manager.updateSettings { it.copy(themeId = Themes.DEFAULT_ID, customTheme = null) }
                onBack()
            }, Modifier.fillMaxWidth())
        }
    }
}

private fun tokenName(token: ThemeToken): Int = when (token) {
    ThemeToken.BG -> R.string.theme_token_bg
    ThemeToken.SURFACE -> R.string.theme_token_surface
    ThemeToken.SURFACE2 -> R.string.theme_token_surface2
    ThemeToken.FG -> R.string.theme_token_fg
    ThemeToken.MUTED -> R.string.theme_token_muted
    ThemeToken.ACCENT -> R.string.theme_token_accent
    ThemeToken.ON_ACCENT -> R.string.theme_token_on_accent
    ThemeToken.BORDER -> R.string.theme_token_border
    ThemeToken.DANGER -> R.string.theme_token_danger
}

/** `#rrggbb` field: a full colour is applied as it is typed; the short `#rgb` form when the field loses focus. */
@Composable
private fun HexField(value: String, onValid: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var text by remember(value) { mutableStateOf(value) }
    val valid = CustomThemes.normalizeHex(text) != null
    BasicTextField(
        value = text,
        onValueChange = { next ->
            text = next.take(8)
            val digits = next.trim().removePrefix("#")
            if (digits.length == 6) CustomThemes.normalizeHex(next)?.let { if (it != value) onValid(it) }
        },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onBackground, fontFamily = FontFamily.Monospace, fontSize = 14.sp),
        cursorBrush = SolidColor(scheme.onBackground),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
        modifier = Modifier.width(104.dp)
            .onFocusChanged { if (!it.isFocused) { CustomThemes.normalizeHex(text)?.let { hex -> if (hex != value) onValid(hex) } ; text = value } },
        decorationBox = { inner ->
            Box(Modifier.border(if (valid) 1.dp else 2.dp, scheme.outline, MonoShape.small).padding(horizontal = 8.dp, vertical = 8.dp)) { inner() }
        },
    )
}

/** Shortest time between two theme updates while a colour slider is dragged. */
private const val DRAG_UPDATE_MS = 200L

/** Hue / saturation / brightness sliders for one colour (flat gradient tracks, a square thumb). */
@Composable
private fun HsvPicker(hex: String, onChange: (String) -> Unit) {
    var hsv by remember { mutableStateOf(CustomThemes.hexToHsv(hex)) }
    // A change from outside (the hex field) replaces the sliders; the hue survives the grey/black colours that lose it.
    // While a finger is down the sliders lead: the theme follows a little behind.
    var dragging by remember { mutableStateOf(false) }
    var sentAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(hex) { if (!dragging && CustomThemes.hsvToHex(hsv) != hex) hsv = CustomThemes.hexToHsv(hex) }
    val change by rememberUpdatedState(onChange)
    // Every change recolours the app and is stored: a few times a second is enough while dragging, the last one always counts.
    fun set(next: Hsv) {
        hsv = next
        dragging = true
        val now = android.os.SystemClock.uptimeMillis()
        if (now - sentAt >= DRAG_UPDATE_MS) { sentAt = now; change(CustomThemes.hsvToHex(next)) }
    }
    fun done() { dragging = false; change(CustomThemes.hsvToHex(hsv)) }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val hues = (0..6).map { hexColor(CustomThemes.hsvToHex(Hsv(it * 60f, 1f, 1f))) }
        PickerSlider(R.string.theme_slider_hue, hsv.h / 360f, Brush.horizontalGradient(hues), ::done) { set(hsv.copy(h = it * 359.99f)) }
        PickerSlider(
            R.string.theme_slider_saturation, hsv.s,
            Brush.horizontalGradient(listOf(hexColor(CustomThemes.hsvToHex(hsv.copy(s = 0f))), hexColor(CustomThemes.hsvToHex(hsv.copy(s = 1f))))), ::done,
        ) { set(hsv.copy(s = it)) }
        PickerSlider(
            R.string.theme_slider_value, hsv.v,
            Brush.horizontalGradient(listOf(Color.Black, hexColor(CustomThemes.hsvToHex(hsv.copy(v = 1f))))), ::done,
        ) { set(hsv.copy(v = it)) }
    }
}

@Composable
private fun PickerSlider(label: Int, fraction: Float, brush: Brush, onDone: () -> Unit, onChange: (Float) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Text(stringResource(label), color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 12.sp)
    Box(
        Modifier.fillMaxWidth().height(36.dp).clip(MonoShape.small).background(brush).border(1.dp, scheme.outline, MonoShape.small)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    onChange((down.position.x / size.width).coerceIn(0f, 1f))
                    drag(down.id) { change ->
                        change.consume()
                        onChange((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                    onDone()
                }
            },
    ) {
        // Thumb: a bar with a dark and a light edge, so it shows on every colour.
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            val x = (maxWidth - 6.dp) * fraction.coerceIn(0f, 1f)
            Box(Modifier.offset(x = x).width(6.dp).fillMaxHeight().background(Color.White).border(1.dp, Color.Black))
        }
    }
}

/** Mock-up of the browser in the colours of [theme]: tab, active tab, address field, heading, muted text with a border, accent and error. */
@Composable
private fun ThemePreview(theme: CustomTheme, modifier: Modifier = Modifier) {
    val bg = hexColor(theme.bg)
    val fg = hexColor(theme.fg)
    val border = hexColor(theme.border)
    val shape = MonoShape.medium
    Column(modifier.fillMaxWidth().clip(shape).background(bg).border(2.dp, border, shape)) {
        Row(
            Modifier.fillMaxWidth().background(hexColor(theme.surface)).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.theme_preview_tab), color = fg, fontSize = 11.sp, modifier = Modifier.border(1.dp, border, MonoShape.small).padding(horizontal = 8.dp, vertical = 4.dp))
            Text(
                stringResource(R.string.theme_preview_active), color = fg, fontSize = 11.sp,
                modifier = Modifier.clip(MonoShape.small).background(hexColor(theme.surface2)).border(1.dp, fg, MonoShape.small).padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Text(
                stringResource(R.string.theme_preview_address), color = fg, fontSize = 11.sp, maxLines = 1,
                modifier = Modifier.weight(1f).clip(MonoShape.small).background(bg).border(1.dp, border, MonoShape.small).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(border))
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.theme_preview_heading), color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.theme_preview_text), color = hexColor(theme.muted), fontSize = 12.sp,
                modifier = Modifier.border(1.dp, border, MonoShape.small).padding(horizontal = 6.dp, vertical = 3.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.theme_preview_accent), color = hexColor(theme.onAccent), fontSize = 12.sp,
                    modifier = Modifier.clip(MonoShape.small).background(hexColor(theme.accent)).padding(horizontal = 10.dp, vertical = 5.dp),
                )
                Text(stringResource(R.string.theme_preview_danger), color = hexColor(theme.danger), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

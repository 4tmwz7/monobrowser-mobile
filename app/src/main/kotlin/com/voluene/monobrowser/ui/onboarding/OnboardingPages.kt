package com.voluene.monobrowser.ui.onboarding

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.settings.AppLanguage
import com.voluene.monobrowser.settings.AppPalette
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.BarStyle
import com.voluene.monobrowser.settings.GestureBindings
import com.voluene.monobrowser.settings.GesturePreset
import com.voluene.monobrowser.settings.Palettes
import com.voluene.monobrowser.settings.SearchEngine
import com.voluene.monobrowser.settings.ThemeMode
import com.voluene.monobrowser.settings.ToolbarPosition
import com.voluene.monobrowser.settings.UiStyle
import com.voluene.monobrowser.ui.common.MonoButton
import com.voluene.monobrowser.ui.common.MonoTextField
import com.voluene.monobrowser.ui.common.PalettePicker
import com.voluene.monobrowser.ui.common.isTop
import com.voluene.monobrowser.ui.common.rememberNavigationMode
import com.voluene.monobrowser.ui.common.rememberWindowClass
import com.voluene.monobrowser.ui.common.shownPalette
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.MonoShape
import com.voluene.monobrowser.ui.theme.accent

private typealias Change = ((AppSettings) -> AppSettings) -> Unit

// ---------------------------------------------------------------------------------------------------------------------
// Pages
// ---------------------------------------------------------------------------------------------------------------------

@Composable
internal fun LanguagePage(settings: AppSettings, onChange: Change) {
    com.voluene.monobrowser.ui.common.AppLogo(size = 80.dp)
    Text(stringResource(R.string.app_name), color = fgColor(), fontSize = 34.sp, fontWeight = FontWeight.Black)
    Body(R.string.onboarding_welcome_pitch, size = 17)
    Heading(R.string.onboarding_language)
    Body(R.string.onboarding_language_hint, dim = true, size = 13)
    Choice(stringResource(R.string.settings_language_system), null, settings.language == AppLanguage.SYSTEM) { onChange { it.copy(language = AppLanguage.SYSTEM) } }
    Choice("Polski", null, settings.language == AppLanguage.PL) { onChange { it.copy(language = AppLanguage.PL) } }
    Choice("English", null, settings.language == AppLanguage.EN) { onChange { it.copy(language = AppLanguage.EN) } }
}

/** Two live miniatures, MATERIAL and MONO; a tap switches the whole app (and so the rest of the flow) to that style. */
@Composable
internal fun LookPage(settings: AppSettings, onChange: Change) {
    val nav = rememberNavigationMode()
    val window = rememberWindowClass()
    val atTop = settings.toolbarPosition.isTop(window)
    val floating = OnboardingLogic.isFloating(settings.barStyle, nav)
    Heading(R.string.ob_look_heading)
    Body(R.string.ob_look_text)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (style in listOf(UiStyle.MATERIAL, UiStyle.MONO)) {
            val material = style == UiStyle.MATERIAL
            SelectCard(settings.uiStyle == style, { onChange { OnboardingLogic.withLook(it, style, Build.VERSION.SDK_INT) } }, Modifier.weight(1f)) {
                BrowserMiniature(MiniSpec(material, settings.cornerRounding > 0 && !material, atTop, floating, nav, !settings.swipeOpensTabs), Modifier.fillMaxWidth())
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioMark(settings.uiStyle == style)
                    Text(
                        stringResource(if (material) R.string.ui_style_material else R.string.ui_style_mono),
                        color = fgColor(), fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp),
                    )
                }
                if (material) Text(stringResource(R.string.ob_look_recommended), color = fgColor().copy(alpha = 0.7f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(
                    stringResource(if (material) R.string.ui_style_material_hint else R.string.ui_style_mono_hint),
                    color = fgColor().copy(alpha = 0.75f), fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** Light / dark / system and the colour palette; the whole flow is repainted at once. */
@Composable
internal fun ColorsPage(settings: AppSettings, onChange: Change) {
    val nav = rememberNavigationMode()
    val window = rememberWindowClass()
    val tokens = LocalUiTokens.current
    val atTop = settings.toolbarPosition.isTop(window)
    val floating = OnboardingLogic.isFloating(settings.barStyle, nav)
    Heading(R.string.ob_colors_heading)
    Body(R.string.ob_colors_text)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BrowserMiniature(MiniSpec(tokens.isMaterial, tokens.rounded, atTop, floating, nav, !settings.swipeOpensTabs), Modifier.height(220.dp))
    }
    SubHeading(R.string.ob_colors_mode)
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(stringResource(R.string.settings_mode_system), settings.themeMode == ThemeMode.SYSTEM, Modifier.weight(1f)) { onChange { it.copy(themeMode = ThemeMode.SYSTEM) } }
        Chip(stringResource(R.string.settings_mode_light), settings.themeMode == ThemeMode.LIGHT, Modifier.weight(1f)) { onChange { it.copy(themeMode = ThemeMode.LIGHT) } }
        Chip(stringResource(R.string.settings_mode_dark), settings.themeMode == ThemeMode.DARK, Modifier.weight(1f)) { onChange { it.copy(themeMode = ThemeMode.DARK) } }
    }
    SubHeading(R.string.ob_colors_palette)
    PalettePicker(
        selected = shownPalette(settings, Build.VERSION.SDK_INT),
        mode = settings.themeMode,
        onSelect = { palette -> onChange { Palettes.choose(it, palette) } },
    )
    if (shownPalette(settings, Build.VERSION.SDK_INT) == AppPalette.DYNAMIC) Body(R.string.ob_colors_dynamic_hint, dim = true, size = 13)
}

/**
 * Search engine list plus a custom address row. The selection always mirrors [AppSettings.searchEngine], except for the
 * custom row while it is open ([customOpen]) without a usable address: then it is flagged with an error and the page's
 * "Next" is disabled (see [OnboardingLogic.searchBlocked]), so the row never claims an engine that is not applied.
 */
@Composable
internal fun SearchPage(
    settings: AppSettings, onChange: Change,
    customOpen: Boolean, onCustomOpen: (Boolean) -> Unit, text: String, onText: (String) -> Unit,
) {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    fun apply(value: String) = OnboardingLogic.withCustomSearch(settings, value)?.let { applied ->
        onChange { it.copy(customSearchUrl = applied.customSearchUrl, searchEngine = SearchEngine.CUSTOM) }
    }
    val invalid = customOpen && OnboardingLogic.withCustomSearch(settings, text) == null
    Heading(R.string.onboarding_search_heading)
    Body(R.string.onboarding_search_text)
    OnboardingLogic.ENGINES.forEach { engine ->
        Choice(engine.displayName, stringResource(engineHint(engine)), !customOpen && settings.searchEngine == engine) {
            onCustomOpen(false)
            focus.clearFocus()
            onChange { it.copy(searchEngine = engine) }
        }
    }
    Choice(stringResource(R.string.ob_engine_custom), stringResource(R.string.ob_engine_custom_hint), customOpen) {
        onCustomOpen(true)
        apply(text)
    }
    if (customOpen) {
        MonoTextField(
            text,
            { value -> onText(value); apply(value) },
            stringResource(R.string.ob_engine_custom_field),
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
            onDone = { focus.clearFocus() },
        )
        if (invalid) {
            Text(
                stringResource(if (text.isBlank()) R.string.ob_engine_custom_empty else R.string.ob_engine_custom_invalid),
                color = MaterialTheme.colorScheme.error, fontSize = 13.sp,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

private fun engineHint(e: SearchEngine): Int = when (e) {
    SearchEngine.GOOGLE -> R.string.ob_engine_google
    SearchEngine.DUCKDUCKGO -> R.string.ob_engine_duckduckgo
    SearchEngine.BING -> R.string.ob_engine_bing
    SearchEngine.BRAVE -> R.string.ob_engine_brave
    SearchEngine.ECOSIA -> R.string.ob_engine_ecosia
    SearchEngine.STARTPAGE -> R.string.ob_engine_startpage
    SearchEngine.CUSTOM -> R.string.ob_engine_custom_hint
}

/** The bar's position and style, with a miniature that follows the choices. */
@Composable
internal fun BarPage(settings: AppSettings, onChange: Change) {
    val nav = rememberNavigationMode()
    val window = rememberWindowClass()
    val atTop = settings.toolbarPosition.isTop(window)
    val floating = OnboardingLogic.isFloating(settings.barStyle, nav)
    val tokens = LocalUiTokens.current
    Heading(R.string.onboarding_toolbar_heading)
    Body(R.string.ob_bar_text)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BrowserMiniature(MiniSpec(tokens.isMaterial, tokens.rounded, atTop, floating, nav, !settings.swipeOpensTabs), Modifier.height(250.dp))
    }
    SubHeading(R.string.ob_bar_position)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(stringResource(R.string.ob_pos_auto), settings.toolbarPosition == ToolbarPosition.AUTO, Modifier.weight(1f)) { onChange { it.copy(toolbarPosition = ToolbarPosition.AUTO) } }
        Chip(stringResource(R.string.ob_pos_bottom), settings.toolbarPosition == ToolbarPosition.BOTTOM, Modifier.weight(1f)) { onChange { it.copy(toolbarPosition = ToolbarPosition.BOTTOM) } }
        Chip(stringResource(R.string.ob_pos_top), settings.toolbarPosition == ToolbarPosition.TOP, Modifier.weight(1f)) { onChange { it.copy(toolbarPosition = ToolbarPosition.TOP) } }
    }
    if (settings.toolbarPosition == ToolbarPosition.AUTO) Body(R.string.onboarding_toolbar_auto_hint, dim = true, size = 13)
    SubHeading(R.string.ob_bar_style)
    Choice(stringResource(R.string.ob_bar_style_auto), stringResource(R.string.ob_bar_style_auto_hint), settings.barStyle == BarStyle.AUTO) { onChange { it.copy(barStyle = BarStyle.AUTO) } }
    Choice(stringResource(R.string.ob_bar_style_floating), stringResource(R.string.ob_bar_style_floating_hint), settings.barStyle == BarStyle.FLOATING) { onChange { it.copy(barStyle = BarStyle.FLOATING) } }
    Choice(stringResource(R.string.ob_bar_style_docked), stringResource(R.string.ob_bar_style_docked_hint), settings.barStyle == BarStyle.DOCKED) { onChange { it.copy(barStyle = BarStyle.DOCKED) } }
    Body(barNoteText(OnboardingLogic.barNote(settings.barStyle, nav, atTop)), dim = true, size = 13)
}

private fun barNoteText(n: BarNavNote): Int = when (n) {
    BarNavNote.AT_TOP -> R.string.ob_bar_note_top
    BarNavNote.RAISED_ABOVE_GESTURE_LINE -> R.string.ob_bar_note_raised
    BarNavNote.TOUCHES_GESTURE_LINE -> R.string.ob_bar_note_touches
    BarNavNote.ABOVE_BUTTONS -> R.string.ob_bar_note_buttons
}

/** NEW / CLASSIC, an endless demo of the three swipes on the miniature, and the list of what each swipe does. */
@Composable
internal fun GesturesPage(settings: AppSettings, onChange: Change) {
    val nav = rememberNavigationMode()
    val window = rememberWindowClass()
    val tokens = LocalUiTokens.current
    val atTop = settings.toolbarPosition.isTop(window)
    val floating = OnboardingLogic.isFloating(settings.barStyle, nav)
    val preset = if (settings.gesturePreset == GesturePreset.CLASSIC) GesturePreset.CLASSIC else GesturePreset.NEW
    Heading(R.string.ob_gestures_heading)
    Body(R.string.ob_gestures_text)
    Choice(stringResource(R.string.ob_preset_new), stringResource(R.string.ob_preset_new_hint), settings.gesturePreset != GesturePreset.CLASSIC) { onChange { GestureBindings.apply(it, GesturePreset.NEW) } }
    Choice(stringResource(R.string.ob_preset_classic), stringResource(R.string.ob_preset_classic_hint), settings.gesturePreset == GesturePreset.CLASSIC) { onChange { GestureBindings.apply(it, GesturePreset.CLASSIC) } }

    val time by rememberInfiniteTransition(label = "gestureDemo").animateFloat(
        0f, GestureDemoMath.MOVES.toFloat(),
        infiniteRepeatable(tween(GestureDemoMath.MOVES * MOVE_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "gestureDemoTime",
    )
    val move by remember { derivedStateOf { time.toInt().coerceIn(0, GestureDemoMath.MOVES - 1) } }
    val barY = MiniLayout.barCenterY(atTop, floating)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BrowserMiniature(
            MiniSpec(tokens.isMaterial, tokens.rounded, atTop, floating, nav, preset == com.voluene.monobrowser.settings.GesturePreset.CLASSIC),
            Modifier.height(280.dp),
            frame = { GestureDemoMath.frame(time, preset, atTop, barY) },
        )
    }
    GestureTips(settings = settings, general = false, highlight = move)
    Body(
        when (OnboardingLogic.gesturesNote(settings.barStyle, nav, atTop)) {
            GesturesNavNote.AT_TOP -> R.string.ob_gestures_note_top
            GesturesNavNote.BUTTONS -> R.string.ob_gestures_note_buttons
            GesturesNavNote.RAISED -> R.string.ob_gestures_note_raised
            GesturesNavNote.DOCKED -> R.string.ob_gestures_note_docked
        },
        dim = true, size = 13,
    )
    Body(R.string.ob_gestures_more, dim = true, size = 13)
}

private const val MOVE_MS = 3400

@Composable
internal fun DefaultBrowserPage(requestDefault: () -> Unit) {
    Heading(R.string.onboarding_default_heading)
    Body(R.string.onboarding_default_text)
    MonoButton(stringResource(R.string.onboarding_default_button), requestDefault, Modifier.fillMaxWidth(), inverted = true)
    Body(R.string.onboarding_privacy_note, dim = true, size = 13)
}

// ---------------------------------------------------------------------------------------------------------------------
// Pieces
// ---------------------------------------------------------------------------------------------------------------------

@Composable
private fun fgColor(): Color = MaterialTheme.colorScheme.onBackground

@Composable
internal fun Heading(res: Int) {
    Text(stringResource(res), color = fgColor(), fontSize = 22.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun SubHeading(res: Int) {
    Text(stringResource(res), color = fgColor(), fontSize = 16.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun Body(res: Int, dim: Boolean = false, size: Int = 15) {
    Text(stringResource(res), color = if (dim) fgColor().copy(alpha = 0.7f) else fgColor(), fontSize = size.sp)
}

/** A round radio mark: an empty ring, or a ring with a dot. */
@Composable
private fun RadioMark(selected: Boolean, modifier: Modifier = Modifier) {
    val mark = if (selected) accent.fill else fgColor().copy(alpha = 0.5f)
    Box(modifier.size(20.dp).border(2.dp, mark, CircleShape), contentAlignment = Alignment.Center) {
        if (selected) Box(Modifier.size(10.dp).background(mark, CircleShape))
    }
}

/**
 * A single choice. MONO: the original outlined box, inverted when selected. MATERIAL: a soft rounded tonal tile with a
 * radio mark and no outline.
 */
@Composable
internal fun Choice(title: String, hint: String?, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val shape = MonoShape.medium
    if (tokens.isMaterial) {
        val tint = accent.fill
        val fill by animateColorAsState(
            if (selected) lerp(scheme.background, tint, 0.16f) else tokens.surface(scheme), tween(tokens.motion.fadeInMs), label = "choiceFill",
        )
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape).background(fill).selectable(selected, onClick = onClick, role = Role.RadioButton).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = scheme.onBackground, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                if (hint != null) Text(hint, color = scheme.onBackground.copy(alpha = 0.7f), fontSize = 13.sp)
            }
            RadioMark(selected, Modifier.padding(start = 12.dp))
        }
    } else {
        val bg = if (selected) accent.fill else scheme.background
        val fg = if (selected) accent.on else scheme.onBackground
        Column(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape).background(bg).border(2.dp, scheme.outline, shape)
                .selectable(selected, onClick = onClick, role = Role.RadioButton).padding(14.dp),
        ) {
            Text(title, color = fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            if (hint != null) Text(hint, color = fg.copy(alpha = 0.75f), fontSize = 13.sp)
        }
    }
}

/** A short choice in a row of them (the bar's position). Inverted when selected, in both styles. */
@Composable
private fun Chip(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val shape = MonoShape.medium
    val bg = if (selected) accent.fill else if (tokens.isMaterial) tokens.surface(scheme) else scheme.background
    val fg = if (selected) accent.on else scheme.onBackground
    Box(
        modifier.heightIn(min = 48.dp).clip(shape).background(bg)
            .then(if (tokens.dividers) Modifier.border(2.dp, scheme.outline, shape) else Modifier)
            .selectable(selected, onClick = onClick, role = Role.RadioButton).padding(horizontal = 4.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** A card holding a miniature and its caption; the selected one is outlined (MONO: thick line, MATERIAL: tonal ring). */
@Composable
private fun SelectCard(selected: Boolean, onClick: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val shape = MonoShape.container
    val border = when {
        selected -> accent.fill
        tokens.dividers -> scheme.outline.copy(alpha = 0.6f)
        else -> Color.Transparent
    }
    Column(
        modifier.clip(shape).background(if (tokens.isMaterial) tokens.surface(scheme) else scheme.background)
            .border(if (selected) 3.dp else 2.dp, border, shape)
            .selectable(selected, onClick = onClick, role = Role.RadioButton).padding(10.dp),
    ) { content() }
}

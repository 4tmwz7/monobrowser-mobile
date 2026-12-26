package com.voluene.monobrowser.ui.common

import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.R
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.MonoShape
import com.voluene.monobrowser.ui.theme.accent

/** Rectangular text button: outlined, or filled when [inverted]. In the MATERIAL style: rounded, tonal fill, no outline. */
@Composable
fun MonoButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, inverted: Boolean = false, enabled: Boolean = true, horizontalPadding: Dp = 14.dp, maxLines: Int = 2) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val bg = if (inverted) accent.fill else tokens.secondaryFill(scheme)
    val fg = if (inverted) accent.on else scheme.onBackground
    // Square, except where it reaches into a rounded screen corner (bottom buttons of full-screen pages).
    val corners = rememberScreenAwareShape()
    Box(
        modifier.then(corners.modifier).clip(corners.shape).background(bg, corners.shape)
            .then(if (tokens.dividers) Modifier.border(1.dp, scheme.outline, corners.shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick).pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = horizontalPadding, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Large system fonts / narrow windows: wraps to a second line (then ellipsis) instead of being cut off.
        Text(
            label, color = fg.copy(alpha = if (enabled) 1f else 0.4f), fontWeight = FontWeight.Medium, fontSize = 14.sp,
            maxLines = maxLines, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

/** Dimmed scrim; a tap on it calls [onDismiss] (null = the scrim does not dismiss). See [ModalHost]. */
@Composable
fun Scrim(onDismiss: (() -> Unit)?, modifier: Modifier = Modifier, content: @Composable ModalScope.() -> Unit) =
    ModalHost(onDismiss, modifier, content)

/**
 * Centered dialog with a hard border (rectangular unless "Rounded corners" is on; no shadow); pops in with a soft spring.
 * In the MATERIAL style: rounded, a tonal surface with a shadow instead of the border.
 */
@Composable
fun MonoDialog(onDismiss: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val source = remember { MutableInteractionSource() }
    val window = rememberWindowClass()
    val containerShape = MonoShape.container
    Scrim(onDismiss) {
        Column(
            // A card of readable width on tablets / DeX (not a strip across the monitor), centred.
            // Kept clear of the status/navigation bars, a cutout and the keyboard; content that does not fit (large
            // fonts, short landscape windows) scrolls inside the border instead of being clipped off-screen.
            Modifier.align(Alignment.Center).safeDrawingPadding().padding(24.dp).maxWidth(window.dialogMaxWidthDp).dialogMotion()
                .then(if (tokens.elevation > 0.dp) Modifier.shadow(tokens.elevation, containerShape) else Modifier)
                .background(tokens.surface(scheme), containerShape)
                .then(if (tokens.dividers) Modifier.border(2.dp, scheme.outline, containerShape) else Modifier)
                // Swallow taps so they do not reach the scrim.
                .clickable(interactionSource = source, indication = null) {}
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/**
 * Full-screen page header with a title and a close button ([showClose] false: none, e.g. the detail pane of the
 * two-pane settings). On wide windows the header and the content are a centred column of readable width
 * ([WindowClass.contentMaxWidthDp]); the background and the hairline stay full width. The header and the content
 * are kept clear of a landscape display cutout and a side navigation bar ([sideSafe]; a parent can consume one side,
 * as the two-pane settings do).
 */
@Composable
fun ScreenScaffold(title: String, onClose: () -> Unit, actions: @Composable () -> Unit = {}, showClose: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val window = rememberWindowClass()
    Column(
        Modifier.fillMaxSize().background(scheme.background).statusBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Side insets go on the header and the content, so the hairline below the header reaches both screen edges
        // (and meets the divider of the two-pane settings).
        val side = WindowInsets.sideSafe
        Row(
            Modifier.windowInsetsPadding(side).maxWidth(window.contentMaxWidthDp).heightIn(min = 56.dp)
                .padding(start = 16.dp, end = if (showClose) 4.dp else 16.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title, color = scheme.onBackground, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            actions()
            if (showClose) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, stringResource(R.string.action_close), tint = scheme.onBackground)
                }
            }
        }
        if (LocalUiTokens.current.dividers) Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outline))
        Column(Modifier.weight(1f).windowInsetsPadding(side).maxWidth(window.contentMaxWidthDp)) { content() }
    }
}

/**
 * Rectangular on/off switch: a hard-edged track with a square thumb that springs across and inverts.
 * In the MATERIAL style: a pill track with a round thumb.
 */
@Composable
fun MonoSwitch(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    // One animated value drives position and colours; it is only read in the draw phase (no recomposition per frame).
    val t = androidx.compose.animation.core.animateFloatAsState(
        if (checked) 1f else 0f, tokens.motion.toggleSpring, label = "switch",
    )
    val on = accent.fill
    val onThumb = accent.on
    val off = scheme.background
    val ink = scheme.onBackground
    val material = tokens.isMaterial
    Box(
        modifier.size(width = 46.dp, height = 26.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .then(if (enabled) Modifier.handCursor() else Modifier.alpha(0.4f))
            .drawBehind {
                val f = t.value.coerceIn(0f, 1f)
                if (material) {
                    val radius = size.height / 2
                    drawRoundRect(
                        androidx.compose.ui.graphics.lerp(androidx.compose.ui.graphics.lerp(off, ink, 0.16f), on, f),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
                    )
                    // The thumb grows a little while it is on; the spring's overshoot moves it, never past the track.
                    val thumbRadius = radius - androidx.compose.ui.unit.Dp(if (f > 0.5f) 4f else 6f).toPx()
                    val travel = size.width - size.height
                    val x = (radius + travel * t.value).coerceIn(radius, radius + travel)
                    drawCircle(
                        androidx.compose.ui.graphics.lerp(ink.copy(alpha = 0.6f), onThumb, f),
                        thumbRadius, androidx.compose.ui.geometry.Offset(x, radius),
                    )
                    return@drawBehind
                }
                drawRect(androidx.compose.ui.graphics.lerp(off, on, f))
                val stroke = 2.dp.toPx()
                drawRect(scheme.outline, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke * 2))
                val inset = 5.dp.toPx()
                val thumb = 16.dp.toPx()
                // Overshoot of the spring stretches the thumb a little instead of moving it past the track.
                val travel = size.width - 2 * inset - thumb
                val x = inset + travel * t.value.coerceIn(0f, 1f)
                val stretch = (kotlin.math.abs(t.value - t.value.coerceIn(0f, 1f)) * travel).coerceAtMost(4.dp.toPx())
                drawRect(
                    androidx.compose.ui.graphics.lerp(ink, onThumb, f),
                    topLeft = androidx.compose.ui.geometry.Offset(if (t.value > 1f) x - stretch else x, (size.height - thumb) / 2),
                    size = androidx.compose.ui.geometry.Size(thumb + stretch, thumb),
                )
            },
    )
}

/** Square checkbox with a label. */
@Composable
fun MonoCheckbox(checked: Boolean, label: String, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange).handCursor().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val boxShape = if (LocalUiTokens.current.isMaterial) MonoShape.small else RectangleShape
        Box(Modifier.size(22.dp).border(2.dp, scheme.outline, boxShape).padding(4.dp)) {
            if (checked) Box(Modifier.fillMaxSize().background(accent.fill, boxShape))
        }
        Text(label, color = scheme.onBackground, fontSize = 16.sp, modifier = Modifier.padding(start = 12.dp))
    }
}

/** Single-line bordered text field. */
@Composable
fun MonoTextField(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    imeAction: ImeAction = ImeAction.Done,
    keyboardType: KeyboardType = KeyboardType.Text,
    onDone: () -> Unit = {},
    focusRequester: FocusRequester? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalUiTokens.current
    val fieldShape = MonoShape.medium
    Box(
        modifier.fillMaxWidth().heightIn(min = 44.dp)
            .then(
                if (tokens.dividers) Modifier.border(1.dp, scheme.outline, fieldShape)
                else Modifier.background(tokens.secondaryFill(scheme), fieldShape),
            )
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        // A password is shown as dots and never goes into the keyboard's dictionary.
        val secret = keyboardType == KeyboardType.Password || keyboardType == KeyboardType.NumberPassword
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onBackground),
            cursorBrush = SolidColor(scheme.onBackground),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = if (secret) false else null, imeAction = imeAction, keyboardType = keyboardType),
            keyboardActions = KeyboardActions(onAny = { onDone() }),
            modifier = Modifier.fillMaxWidth().let { if (focusRequester != null) it.focusRequester(focusRequester) else it },
            decorationBox = { inner ->
                if (value.isEmpty()) Text(hint, color = scheme.onBackground.copy(alpha = 0.5f), fontSize = 14.sp, maxLines = 1)
                inner()
            },
        )
    }
}

/** Dialog with one tappable row per option; the selected one is marked with a filled square. */
@Composable
fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val dotShape = if (LocalUiTokens.current.isMaterial) androidx.compose.foundation.shape.CircleShape else RectangleShape
    MonoDialog(onDismiss) {
        Text(title, color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        options.forEach { (value, label) ->
            Row(
                Modifier.fillMaxWidth().clickable { onSelect(value); onDismiss() }.handCursor().padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(18.dp).border(2.dp, scheme.outline, dotShape).padding(3.dp)) {
                    if (value == selected) Box(Modifier.fillMaxSize().background(accent.fill, dotShape))
                }
                Text(label, color = scheme.onBackground, fontSize = 16.sp, modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
}

/** Dialog with one text field and OK / Cancel; [validate] enables OK. */
@Composable
fun TextInputDialog(
    title: String,
    initial: String,
    hint: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    validate: (String) -> Boolean = { it.isNotBlank() },
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val scheme = MaterialTheme.colorScheme
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    MonoDialog(onDismiss) {
        Text(title, color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        MonoTextField(text, { text = it }, hint, keyboardType = keyboardType, focusRequester = focus, onDone = { if (validate(text)) { onConfirm(text); onDismiss() } })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.dialog_cancel), onDismiss, Modifier.weight(1f))
            MonoButton(confirmLabel, { onConfirm(text); onDismiss() }, Modifier.weight(1f), inverted = true, enabled = validate(text))
        }
    }
}

/** Confirmation dialog (message + Cancel / [confirmLabel]). */
@Composable
fun ConfirmDialog(title: String, message: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    MonoDialog(onDismiss) {
        Text(title, color = scheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(message, color = scheme.onBackground)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoButton(stringResource(R.string.dialog_cancel), onDismiss, Modifier.weight(1f))
            MonoButton(confirmLabel, { onConfirm(); onDismiss() }, Modifier.weight(1f), inverted = true)
        }
    }
}

/** Full-width hairline (not drawn in the MATERIAL style). */
@Composable
fun HairLine(modifier: Modifier = Modifier) {
    if (!LocalUiTokens.current.dividers) return // MATERIAL: rows are told apart by spacing, not by lines
    Box(modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
}

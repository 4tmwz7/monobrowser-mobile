package com.voluene.monobrowser.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.voluene.monobrowser.settings.AppPalette
import com.voluene.monobrowser.settings.CustomTheme
import com.voluene.monobrowser.settings.ResolvedTheme
import com.voluene.monobrowser.settings.ThemeMode
import com.voluene.monobrowser.settings.UiStyle
import com.voluene.monobrowser.settings.Themes

/** Strictly flat; rectangular unless "Rounded corners" is on or the style is MATERIAL (see [MonoShapes]). Colours: see `Themes.resolve`. */
private fun materialShapes(shapes: MonoShapes) = Shapes(
    extraSmall = RoundedCornerShape(shapes.radius(ShapeSize.Small)),
    small = RoundedCornerShape(shapes.radius(ShapeSize.Small)),
    medium = RoundedCornerShape(shapes.radius(ShapeSize.Medium)),
    large = RoundedCornerShape(shapes.radius(ShapeSize.Container)),
    extraLarge = RoundedCornerShape(shapes.radius(ShapeSize.Container)),
) // zero radius == rectangle (Shapes needs CornerBasedShape)

fun hexColor(hex: String): Color = Color(("FF" + hex.removePrefix("#")).toLong(16))

private fun ResolvedTheme.toColorScheme() =
    if (dark) {
        darkColorScheme(
            primary = hexColor(primary), onPrimary = hexColor(onPrimary),
            secondary = hexColor(onSurfaceVariant), onSecondary = hexColor(background),
            background = hexColor(background), onBackground = hexColor(onBackground),
            surface = hexColor(background), onSurface = hexColor(onBackground),
            surfaceVariant = hexColor(surfaceVariant), onSurfaceVariant = hexColor(onSurfaceVariant),
            outline = hexColor(outline), outlineVariant = hexColor(outlineVariant),
            error = hexColor(error), onError = hexColor(onError),
        )
    } else {
        lightColorScheme(
            primary = hexColor(primary), onPrimary = hexColor(onPrimary),
            secondary = hexColor(onSurfaceVariant), onSecondary = hexColor(background),
            background = hexColor(background), onBackground = hexColor(onBackground),
            surface = hexColor(background), onSurface = hexColor(onBackground),
            surfaceVariant = hexColor(surfaceVariant), onSurfaceVariant = hexColor(onSurfaceVariant),
            outline = hexColor(outline), outlineVariant = hexColor(outlineVariant),
            error = hexColor(error), onError = hexColor(onError),
        )
    }

/**
 * Applies the chosen colour theme live (see `Themes.resolve`); also tints the system bars and the window. [uiStyle]
 * picks the look of the components ([LocalUiTokens]): MATERIAL is always rounded (and blurs by [blurStrength]),
 * MONO only with [cornerRounding] (0..100 %) above 0.
 */
@Composable
fun MonoTheme(
    themeId: String = Themes.DEFAULT_ID,
    mode: ThemeMode = ThemeMode.SYSTEM,
    custom: CustomTheme? = null,
    cornerRounding: Int = 0,
    uiStyle: UiStyle = UiStyle.MONO,
    palette: AppPalette = AppPalette.MONO,
    blurStrength: Int = com.voluene.monobrowser.settings.AppSettings.DEFAULT_BLUR_STRENGTH,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val context = LocalContext.current
    // Keyed on the configuration too: a new wallpaper changes the dynamic colours.
    val configuration = LocalConfiguration.current
    val resolved = remember(themeId, mode, systemDark, custom, palette, context, configuration) {
        Themes.resolve(themeId, mode, systemDark, custom, palette, dynamicThemeProvider(context))
    }
    val scheme = remember(resolved) { resolved.toColorScheme() }
    // A colour palette fills controls with its primary colour; everything else keeps the text colour ([accent]).
    val accented = palette != AppPalette.MONO && Themes.usesPalette(themeId, custom)
    val accent = remember(scheme, accented) { if (accented) Accent(scheme.primary, scheme.onPrimary) else null }
    SideEffect {
        (context as? Activity)?.window?.let { window ->
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = !resolved.dark
            controller.isAppearanceLightNavigationBars = !resolved.dark
            window.decorView.setBackgroundColor(scheme.background.toArgb())
        }
    }
    val material = uiStyle == UiStyle.MATERIAL
    val monoShapes = rememberMonoShapes(cornerRounding > 0 || material, material, MonoShapes.scaleOf(cornerRounding))
    val shapes = remember(monoShapes) { materialShapes(monoShapes) }
    val tokens = remember(uiStyle, cornerRounding, blurStrength) { UiTokens.create(uiStyle, cornerRounding, Build.VERSION.SDK_INT, blurStrength) }
    CompositionLocalProvider(LocalMonoShapes provides monoShapes, LocalUiTokens provides tokens, LocalAccent provides accent) {
        MaterialTheme(colorScheme = scheme, shapes = shapes, content = content)
    }
}

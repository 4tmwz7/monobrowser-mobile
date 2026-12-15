package com.voluene.monobrowser.ui.theme

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent

/**
 * Blurs the whole [View] (the WebView of the page behind a sidebar, menu or sheet) with a render effect: Android 12+
 * only, a no-op below (there the scrim of [uiScrim] is all the dimming). A radius of 0 or less clears the blur.
 * Cheap enough for one view; never use it on something that is redrawn every frame.
 */
fun View.setUiBlur(radiusPx: Float) {
    if (Build.VERSION.SDK_INT < UiTokens.BLUR_MIN_SDK) return
    if (radiusPx <= 0f) setRenderEffect(null)
    else setRenderEffect(RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP))
}

/** Removes the blur of [setUiBlur]. */
fun View.clearUiBlur() {
    if (Build.VERSION.SDK_INT >= UiTokens.BLUR_MIN_SDK) setRenderEffect(null)
}

/**
 * Dims what is behind this modifier with the black veil of the current style ([UiTokens.scrimAlpha] x [progress], 0..1).
 * [progress] is read while drawing, so animating it does not recompose.
 */
@Composable
fun Modifier.uiScrim(progress: () -> Float): Modifier {
    val tokens = LocalUiTokens.current
    return drawWithContent {
        drawContent()
        val p = progress()
        if (p > 0f) drawRect(tokens.scrimColor(p))
    }
}

/** [uiScrim] for a fixed [progress]. */
@Composable
fun Modifier.uiScrim(progress: Float): Modifier = uiScrim { progress }

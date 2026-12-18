package com.voluene.monobrowser.widget

import com.voluene.monobrowser.R
import com.voluene.monobrowser.settings.UiStyle

/**
 * Looks of the widgets: MATERIAL (rounded, Material You colours on Android 12+) or MONO (square, black and white, thin
 * borders; rounded with "Corner rounding" above 0) from `settings.uiStyle`. The style only picks the layout: all colours and
 * backgrounds are theme attributes in the XML (`values/widget_themes.xml`), which the launcher resolves itself, so
 * light / dark (and the wallpaper colours) follow the system without this app running. Code must not set colours.
 */
class WidgetStyle(private val style: UiStyle, private val rounded: Boolean) {
    private val material: Boolean get() = style == UiStyle.MATERIAL

    fun layout(kind: WidgetKind): Int {
        val (m, mono, monoRound) = when (kind) {
            WidgetKind.QUICK -> Triple(R.layout.widget_quick, R.layout.widget_quick_mono, R.layout.widget_quick_mono_round)
            WidgetKind.READING -> Triple(R.layout.widget_reading, R.layout.widget_reading_mono, R.layout.widget_reading_mono_round)
            WidgetKind.TILES -> Triple(R.layout.widget_tiles, R.layout.widget_tiles_mono, R.layout.widget_tiles_mono_round)
            WidgetKind.NOTE -> Triple(R.layout.widget_note, R.layout.widget_note_mono, R.layout.widget_note_mono_round)
            WidgetKind.DOWNLOADS -> Triple(R.layout.widget_downloads, R.layout.widget_downloads_mono, R.layout.widget_downloads_mono_round)
            WidgetKind.READ_ALOUD -> Triple(R.layout.widget_readaloud, R.layout.widget_readaloud_mono, R.layout.widget_readaloud_mono_round)
        }
        return when {
            material -> m
            rounded -> monoRound
            else -> mono
        }
    }

    /** Mono headings are upper case (as in the app's own lists). */
    fun heading(text: String): String = if (material) text else text.uppercase()
}

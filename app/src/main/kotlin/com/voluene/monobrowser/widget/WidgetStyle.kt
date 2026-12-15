package com.voluene.monobrowser.widget

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.widget.RemoteViews
import com.voluene.monobrowser.R
import com.voluene.monobrowser.settings.UiStyle

/** Colour roles of a widget; [WidgetStyle] maps them to the Material or the Mono palette. */
enum class WidgetRole { FG, MUTED, ON_ACCENT }

/**
 * Looks of the widgets: MATERIAL (rounded, Material You colours on Android 12+) or MONO (square, black and white, thin
 * borders) from `settings.uiStyle`; light or dark follows the system. Layouts are written in the Material look (that is
 * what the widget picker previews); this overrides backgrounds and colours per style. On Android 12+ the light and dark
 * value of a colour are both sent, so a theme switch needs no update; older launchers get the current one and are
 * refreshed the next time the app starts.
 */
class WidgetStyle(private val context: Context, val style: UiStyle, private val rounded: Boolean) {
    val material: Boolean get() = style == UiStyle.MATERIAL

    private val light: Context by lazy { themed(night = false) }
    private val dark: Context by lazy { themed(night = true) }

    private fun themed(night: Boolean): Context {
        val config = Configuration(context.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        return context.createConfigurationContext(config)
    }

    private fun colorRes(role: WidgetRole): Int = if (material) {
        when (role) {
            WidgetRole.FG -> R.color.wm_fg
            WidgetRole.MUTED -> R.color.wm_muted
            WidgetRole.ON_ACCENT -> R.color.wm_on_accent
        }
    } else {
        when (role) {
            WidgetRole.FG -> R.color.wo_fg
            WidgetRole.MUTED -> R.color.wo_muted
            WidgetRole.ON_ACCENT -> R.color.wo_on_accent
        }
    }

    fun background(views: RemoteViews, rootId: Int) {
        val res = when {
            material -> R.drawable.widget_bg_material
            rounded -> R.drawable.widget_bg_mono_round
            else -> R.drawable.widget_bg_mono
        }
        views.setInt(rootId, "setBackgroundResource", res)
    }

    /** Soft filled chip (Material) or thin bordered box (Mono). */
    fun chip(views: RemoteViews, id: Int) {
        val res = when {
            material -> R.drawable.widget_chip_material
            rounded -> R.drawable.widget_chip_mono_round
            else -> R.drawable.widget_chip_mono
        }
        views.setInt(id, "setBackgroundResource", res)
    }

    /** The primary button: filled pill (Material) or filled square (Mono); its icon is [WidgetRole.ON_ACCENT]. */
    fun button(views: RemoteViews, id: Int) {
        val res = when {
            material -> R.drawable.widget_btn_material
            rounded -> R.drawable.widget_btn_mono_round
            else -> R.drawable.widget_btn_mono
        }
        views.setInt(id, "setBackgroundResource", res)
    }

    fun text(views: RemoteViews, id: Int, role: WidgetRole) {
        val res = colorRes(role)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) views.setColorInt(id, "setTextColor", light.getColor(res), dark.getColor(res))
        else views.setTextColor(id, context.getColor(res))
    }

    fun icon(views: RemoteViews, id: Int, role: WidgetRole) {
        val res = colorRes(role)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) views.setColorInt(id, "setColorFilter", light.getColor(res), dark.getColor(res))
        else views.setInt(id, "setColorFilter", context.getColor(res))
    }

    /** Shows the progress bar of the current style and hides the other (each row has both, see widget_downloads.xml). */
    fun bar(views: RemoteViews, materialBarId: Int, monoBarId: Int, visible: Boolean) {
        views.setViewVisibility(materialBarId, if (visible && material) android.view.View.VISIBLE else android.view.View.GONE)
        views.setViewVisibility(monoBarId, if (visible && !material) android.view.View.VISIBLE else android.view.View.GONE)
    }

    /** Mono headings are upper case (as in the app's own lists). */
    fun heading(text: String): String = if (material) text else text.uppercase()
}

package com.voluene.monobrowser.browser

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.voluene.monobrowser.MainActivity
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.ui.start.monogram

/**
 * "Add to home screen": an icon on the launcher that opens one page ([ShortcutManagerCompat.requestPinShortcut]; the
 * launcher asks the user). The icon is the site's own one when a sharp enough copy is stored, else its letter. The
 * shortcut is an ordinary "view this address" intent for our own Activity.
 */
object HomeShortcut {
    /** The name offered in the dialog: the page's title, or its site when it has none. Pure. */
    fun defaultLabel(title: String, url: String): String =
        title.trim().ifEmpty { TopSites.hostKey(url) ?: url }.take(MAX_LABEL).trim()

    /** One icon per address: adding a page again updates its icon instead of leaving two. Pure. */
    fun id(url: String): String = "page:" + java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        .take(12).joinToString("") { "%02x".format(it) }

    fun supported(context: Context): Boolean = runCatching { ShortcutManagerCompat.isRequestPinShortcutSupported(context) }.getOrDefault(false)

    /** Asks the launcher to add the icon; false when it cannot. [icon] is the site's stored icon, if any. */
    fun request(context: Context, url: String, label: String, icon: Bitmap?): Boolean = runCatching {
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(url), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val name = label.trim().take(MAX_LABEL).ifEmpty { defaultLabel("", url) }
        val shortcut = ShortcutInfoCompat.Builder(context, id(url))
            .setShortLabel(name)
            .setLongLabel(name)
            .setIcon(IconCompat.createWithAdaptiveBitmap(draw(icon, monogram(TopSites.label(TopSites.hostKey(url).orEmpty())))))
            .setIntent(open)
            .build()
        ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }.getOrDefault(false)

    /** An adaptive icon layer (108 dp canvas, the launcher shows the middle 72 dp): the site icon on white, or its letters on black. */
    internal fun draw(icon: Bitmap?, letters: String): Bitmap {
        val bitmap = Bitmap.createBitmap(CANVAS, CANVAS, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val sharp = icon?.takeIf { FaviconPolicy.isSharpEnough(it.width, it.height) }
        if (sharp != null) {
            canvas.drawColor(Color.WHITE)
            val scale = ICON.toFloat() / maxOf(sharp.width, sharp.height)
            val w = sharp.width * scale
            val h = sharp.height * scale
            val left = (CANVAS - w) / 2f
            val top = (CANVAS - h) / 2f
            canvas.drawBitmap(sharp, null, RectF(left, top, left + w, top + h), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        } else {
            canvas.drawColor(Color.BLACK)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = if (letters.length > 1) ICON * 0.7f else ICON * 0.95f
            }
            canvas.drawText(letters, CANVAS / 2f, CANVAS / 2f - (paint.ascent() + paint.descent()) / 2f, paint)
        }
        return bitmap
    }

    private const val MAX_LABEL = 60
    private const val CANVAS = 432
    /** Fits the 66 dp circle every launcher mask keeps. */
    private const val ICON = 176
}

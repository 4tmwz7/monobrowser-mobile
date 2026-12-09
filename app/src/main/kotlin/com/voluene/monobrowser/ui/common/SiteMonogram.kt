package com.voluene.monobrowser.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.data.TopSites
import com.voluene.monobrowser.ui.start.monogram

/**
 * The site's monogram in a square: the app's monochrome stand-in for a favicon (lists, start page, tab grid). A blank tab
 * (no site) gets a "+" drawn in the middle instead of a letter: a text glyph (a bullet or a plus) sits on the text baseline
 * and looked like a stray mark at the bottom of an empty square at this size.
 */
@Composable
fun SiteMonogram(url: String, modifier: Modifier = Modifier, size: Dp = 32.dp, color: Color = MaterialTheme.colorScheme.onBackground) {
    val key = TopSites.hostKey(url)
    Box(modifier.size(size).border(1.dp, color, com.voluene.monobrowser.ui.theme.MonoShape.small), contentAlignment = Alignment.Center) {
        if (key == null) {
            Canvas(Modifier.size(size * 0.5f)) {
                val stroke = (size.toPx() * 0.09f).coerceAtLeast(1f)
                drawLine(color, Offset(0f, this.size.height / 2f), Offset(this.size.width, this.size.height / 2f), stroke)
                drawLine(color, Offset(this.size.width / 2f, 0f), Offset(this.size.width / 2f, this.size.height), stroke)
            }
        } else {
            Text(
                monogram(TopSites.label(key)), color = color,
                fontSize = (size.value * 0.4f).sp, fontWeight = FontWeight.Bold, maxLines = 1,
            )
        }
    }
}

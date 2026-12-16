package com.voluene.monobrowser.ui.notes

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voluene.monobrowser.util.MdBlock
import com.voluene.monobrowser.util.MdSpan
import com.voluene.monobrowser.util.MdTask
import com.voluene.monobrowser.ui.theme.LocalUiTokens
import com.voluene.monobrowser.ui.theme.MonoShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import com.voluene.monobrowser.util.MarkdownLite

/**
 * Draws [MarkdownLite] output: monochrome, rectangular; links call [onLink] (always http/https). Checkboxes of
 * `- [ ]` items are tappable when [onToggleTask] is given (it gets the 0-based source line of the item).
 */
@Composable
fun MarkdownView(markdown: String, onLink: (String) -> Unit, modifier: Modifier = Modifier, onToggleTask: ((Int) -> Unit)? = null) {
    val scheme = MaterialTheme.colorScheme
    val blocks = remember(markdown) { MarkdownLite.parse(markdown) }
    val currentOnLink by rememberUpdatedState(onLink)
    val stableOnLink = remember { { url: String -> currentOnLink(url) } }
    val currentOnToggle by rememberUpdatedState(onToggleTask)
    val hasToggle = onToggleTask != null
    val stableOnToggle = remember(hasToggle) {
        if (hasToggle) { line: Int -> currentOnToggle?.invoke(line); Unit } else null
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        blocks.forEachIndexed { index, block ->
            key(index) {
                MarkdownBlock(block, stableOnLink, scheme.surfaceVariant, stableOnToggle)
            }
        }
    }
}

@Composable
private fun MarkdownBlock(block: MdBlock, onLink: (String) -> Unit, codeBackground: Color, onToggleTask: ((Int) -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    val fg = scheme.onBackground
    when (block) {
        is MdBlock.Heading -> Text(
            rememberAnnotated(block.spans, onLink, codeBackground), color = fg, fontWeight = FontWeight.Bold,
            fontSize = when (block.level) { 1 -> 24.sp; 2 -> 20.sp; 3 -> 17.sp; else -> 15.sp },
        )
        is MdBlock.Paragraph -> Text(rememberAnnotated(block.spans, onLink, codeBackground), color = fg, fontSize = 15.sp)
        is MdBlock.Bullets -> block.items.forEachIndexed { index, item ->
            val task = block.tasks.getOrNull(index)
            if (task != null) TaskItem(task, item, onLink, codeBackground, onToggleTask)
            else Item("▪", item, onLink, codeBackground)
        }
        is MdBlock.Numbered -> block.items.forEachIndexed { index, item -> Item("${index + 1}.", item, onLink, codeBackground) }
        is MdBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(scheme.outline))
            Text(
                rememberAnnotated(block.spans, onLink, codeBackground), color = fg.copy(alpha = 0.8f), fontSize = 15.sp,
                fontStyle = FontStyle.Italic, modifier = Modifier.padding(start = 10.dp),
            )
        }
        is MdBlock.Code -> Box(
            Modifier.fillMaxWidth().clip(com.voluene.monobrowser.ui.theme.MonoShape.medium).background(codeBackground).border(1.dp, scheme.outlineVariant, com.voluene.monobrowser.ui.theme.MonoShape.medium)
                .horizontalScroll(rememberScrollState()).padding(10.dp),
        ) { Text(block.text, color = fg, fontFamily = FontFamily.Monospace, fontSize = 13.sp, softWrap = false) }
        MdBlock.Rule -> Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outline))
    }
}

@Composable
private fun rememberAnnotated(spans: List<MdSpan>, onLink: (String) -> Unit, codeBackground: Color): AnnotatedString =
    remember(spans, onLink, codeBackground) { annotated(spans, onLink, codeBackground) }

@Composable
private fun Item(marker: String, spans: List<MdSpan>, onLink: (String) -> Unit, codeBackground: Color) {
    val fg = MaterialTheme.colorScheme.onBackground
    Row {
        Text(marker, color = fg, fontSize = 15.sp, modifier = Modifier.width(24.dp))
        Text(rememberAnnotated(spans, onLink, codeBackground), color = fg, fontSize = 15.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun TaskItem(task: MdTask, spans: List<MdSpan>, onLink: (String) -> Unit, codeBackground: Color, onToggle: ((Int) -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    val fg = scheme.onBackground
    val boxShape = if (LocalUiTokens.current.isMaterial) MonoShape.small else RectangleShape
    Row(
        Modifier.fillMaxWidth().then(
            if (onToggle != null) Modifier.toggleable(value = task.checked, role = Role.Checkbox) { onToggle(task.line) } else Modifier,
        ),
        verticalAlignment = Alignment.Top,
    ) {
        // The 48 dp wide row is the tap target; the visible box is 20 dp.
        Box(Modifier.width(28.dp).padding(top = 2.dp)) {
            Box(Modifier.size(20.dp).border(2.dp, scheme.outline, boxShape).padding(3.dp)) {
                if (task.checked) Box(Modifier.fillMaxSize().background(fg, boxShape))
            }
        }
        val text = rememberAnnotated(spans, onLink, codeBackground)
        Text(
            text, color = if (task.checked) fg.copy(alpha = 0.55f) else fg, fontSize = 15.sp,
            textDecoration = if (task.checked) TextDecoration.LineThrough else null,
            modifier = Modifier.weight(1f).padding(vertical = 2.dp),
        )
    }
}

private fun annotated(spans: List<MdSpan>, onLink: (String) -> Unit, codeBackground: Color): AnnotatedString = buildAnnotatedString {
    for (span in spans) {
        val base = SpanStyle(
            fontWeight = if (span.bold) FontWeight.Bold else null,
            fontStyle = if (span.italic) FontStyle.Italic else null,
        )
        when (span.kind) {
            MdSpan.Kind.TEXT -> withStyle(base) { append(span.text) }
            MdSpan.Kind.CODE -> withStyle(base.merge(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground))) { append(span.text) }
            MdSpan.Kind.LINK -> {
                val url = span.url.orEmpty()
                val link = LinkAnnotation.Clickable(
                    tag = url,
                    styles = TextLinkStyles(base.merge(SpanStyle(textDecoration = TextDecoration.Underline))),
                ) { onLink(url) }
                withLink(link) { append(span.text) }
            }
        }
    }
}

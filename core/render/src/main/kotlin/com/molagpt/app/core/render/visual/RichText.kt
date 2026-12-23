package com.molagpt.app.core.render.visual

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import com.molagpt.app.core.render.latexInlineBitmap

private val MARKS = Regex("""\*\*(?:(?!\*\*)[^\n])+\*\*|`[^`\n]+`|\$[^$\n]+\$""")

/** 「$3 到 $5」里的美元符号也成对出现：看起来像数学式的才排成公式。 */
private val FORMULA = Regex("""[\\^_=]|^\$[^\s\u4e00-\u9fff]*[A-Za-z][^\s\u4e00-\u9fff]*\$$""")

/** mola-ui 文字里允许的少量标记：**加粗**、`代码`、$公式$。不是 Markdown，没有段落和列表。 */
@Composable
internal fun RichText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    softWrap: Boolean = true,
) {
    val fontPx = with(LocalDensity.current) { style.fontSize.toPx() }
    val (annotated, inline) = remember(text, fontPx, color) { annotate(text, fontPx, color.toArgb()) }
    Text(
        text = annotated,
        modifier = modifier,
        style = style,
        color = color,
        maxLines = maxLines,
        softWrap = softWrap,
        overflow = TextOverflow.Ellipsis,
        inlineContent = inline,
    )
}

private fun annotate(text: String, fontPx: Float, argb: Int): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    val inline = LinkedHashMap<String, InlineTextContent>()
    val annotated = buildAnnotatedString {
        var at = 0
        for (match in MARKS.findAll(text)) {
            append(text.substring(at, match.range.first))
            at = match.range.last + 1
            val part = match.value
            val formula = if (part[0] == '$' && FORMULA.containsMatchIn(part)) latexInlineBitmap(part.trim('$'), fontPx, argb) else null
            when {
                part[0] == '*' -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(part.substring(2, part.length - 2)) }
                part[0] == '`' -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(part.trim('`')) }
                formula != null -> {
                    val id = "f${inline.size}"
                    appendInlineContent(id, part)
                    inline[id] = InlineTextContent(
                        Placeholder((formula.width / fontPx).em, (formula.height / fontPx).em, PlaceholderVerticalAlign.TextCenter),
                    ) { Image(formula.asImageBitmap(), contentDescription = part.trim('$'), modifier = Modifier.fillMaxSize()) }
                }
                else -> append(part)
            }
        }
        append(text.substring(at))
    }
    return annotated to inline
}
